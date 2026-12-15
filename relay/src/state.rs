//! In-memory temporary encrypted envelope store and online session router.
//!
//! Privacy & minimalism guarantees:
//! - No accounts, no user profiles, no plaintext message storage, no disk persistence.
//! - Envelopes are stored strictly as opaque `MeshPacket` bytes in memory until either
//!   the authenticated recipient sends `AckDelivery` or `packet.expires_at` elapses.
//! - Online presence is ephemeral and vanishes immediately on disconnect.

use std::collections::{BTreeMap, VecDeque};
use std::sync::mpsc::SyncSender;
use std::sync::{Arc, Mutex};

use miso_core::identity::RoutingId;
use miso_core::protocol::{MeshPacket, PacketId, RelayServerMsg, MAX_PRESENCE_QUERY};

/// Maximum queued encrypted envelopes per recipient mailbox.
pub const MAX_QUEUE_PER_RECIPIENT: usize = 128;
/// Maximum total queued encrypted envelopes across all mailboxes.
pub const MAX_TOTAL_QUEUED: usize = 8_192;
/// Per-connection outbound envelope rate limit per 60-second window.
pub const RATE_WINDOW_SECS: u64 = 60;
pub const MAX_ENVELOPES_PER_WINDOW: u32 = 90;
/// Bounded per-client outbound frame channel depth.
pub const CLIENT_CHANNEL_BOUND: usize = 256;

#[derive(Clone)]
pub struct QueuedEnvelope {
    pub packet: MeshPacket,
}

struct LiveSession {
    conn_id: u64,
    tx: SyncSender<Vec<u8>>,
}

struct InnerState {
    next_conn_id: u64,
    sessions: BTreeMap<RoutingId, LiveSession>,
    queues: BTreeMap<RoutingId, VecDeque<QueuedEnvelope>>,
    total_queued: usize,
}

#[derive(Clone)]
pub struct RelayState {
    inner: Arc<Mutex<InnerState>>,
}

impl Default for RelayState {
    fn default() -> Self {
        Self::new()
    }
}

impl RelayState {
    pub fn new() -> Self {
        Self {
            inner: Arc::new(Mutex::new(InnerState {
                next_conn_id: 1,
                sessions: BTreeMap::new(),
                queues: BTreeMap::new(),
                total_queued: 0,
            })),
        }
    }

    /// Registers an authenticated connection for `routing_id` and returns `(conn_id, queued_packets)`.
    /// Replaces any stale session for the same `routing_id`.
    pub fn register_session(
        &self,
        routing_id: RoutingId,
        tx: SyncSender<Vec<u8>>,
        now: u64,
    ) -> (u64, Vec<MeshPacket>) {
        let mut g = self.inner.lock().expect("relay state lock");
        let conn_id = g.next_conn_id;
        g.next_conn_id = g.next_conn_id.wrapping_add(1).max(1);
        g.sessions.insert(routing_id, LiveSession { conn_id, tx });

        let mut packets = Vec::new();
        let mut removed_expired = 0usize;
        if let Some(q) = g.queues.get_mut(&routing_id) {
            let before = q.len();
            q.retain(|env| env.packet.expires_at > now);
            removed_expired = before - q.len();
            packets.extend(q.iter().map(|e| e.packet.clone()));
        }
        g.total_queued = g.total_queued.saturating_sub(removed_expired);
        if g.queues.get(&routing_id).is_some_and(VecDeque::is_empty) {
            g.queues.remove(&routing_id);
        }
        (conn_id, packets)
    }

    /// Unregisters a session on disconnect (only if `conn_id` is still the active session).
    pub fn unregister_session(&self, routing_id: &RoutingId, conn_id: u64) {
        let mut g = self.inner.lock().expect("relay state lock");
        if g.sessions
            .get(routing_id)
            .is_some_and(|s| s.conn_id == conn_id)
        {
            g.sessions.remove(routing_id);
        }
    }

    /// Stores an encrypted envelope in the recipient's temporary queue (deduplicated by `packet.id`)
    /// and attempts immediate push if the recipient is currently connected.
    /// Returns `(accepted, recipient_online)`.
    pub fn enqueue_and_route(
        &self,
        recipient: RoutingId,
        packet: MeshPacket,
        now: u64,
    ) -> (bool, bool) {
        if !packet.is_acceptable(now) {
            return (false, false);
        }

        let mut g = self.inner.lock().expect("relay state lock");
        if g.total_queued >= MAX_TOTAL_QUEUED {
            Self::evict_expired_locked(&mut g, now);
            if g.total_queued >= MAX_TOTAL_QUEUED {
                return (false, g.sessions.contains_key(&recipient));
            }
        }

        let mut delta: isize = 0;
        let is_duplicate = {
            let q = g.queues.entry(recipient).or_default();
            let before = q.len();
            q.retain(|e| e.packet.expires_at > now);
            delta -= (before - q.len()) as isize;

            if q.iter().any(|e| e.packet.id == packet.id) {
                true
            } else {
                while q.len() >= MAX_QUEUE_PER_RECIPIENT {
                    q.pop_front();
                    delta -= 1;
                }
                q.push_back(QueuedEnvelope {
                    packet: packet.clone(),
                });
                delta += 1;
                false
            }
        };

        if delta > 0 {
            g.total_queued = g.total_queued.saturating_add(delta as usize);
        } else if delta < 0 {
            g.total_queued = g.total_queued.saturating_sub((-delta) as usize);
        }

        let online_tx = g.sessions.get(&recipient).map(|s| s.tx.clone());
        let recipient_online = online_tx.is_some();
        drop(g);

        if !is_duplicate {
            if let Some(tx) = online_tx {
                let frame = miso_core::protocol::encode(&RelayServerMsg::Deliver { packet });
                let _ = tx.try_send(frame);
            }
        }

        (true, recipient_online)
    }

    /// Permanently removes a temporary encrypted envelope once the authenticated recipient confirms receipt.
    pub fn ack_delivery(&self, recipient: &RoutingId, packet_id: &PacketId) {
        let mut g = self.inner.lock().expect("relay state lock");
        let mut removed = 0usize;
        let mut empty = false;
        if let Some(q) = g.queues.get_mut(recipient) {
            let before = q.len();
            q.retain(|e| e.packet.id != *packet_id);
            removed = before - q.len();
            empty = q.is_empty();
        }
        if empty {
            g.queues.remove(recipient);
        }
        g.total_queued = g.total_queued.saturating_sub(removed);
    }

    /// Returns the subset of queried routing IDs currently connected to this relay.
    pub fn query_presence(&self, routing_ids: &[RoutingId]) -> Vec<RoutingId> {
        let g = self.inner.lock().expect("relay state lock");
        routing_ids
            .iter()
            .take(MAX_PRESENCE_QUERY)
            .copied()
            .filter(|rid| g.sessions.contains_key(rid))
            .collect()
    }

    /// Purges all expired encrypted envelopes across all mailboxes.
    pub fn sweep_expired(&self, now: u64) -> usize {
        let mut g = self.inner.lock().expect("relay state lock");
        Self::evict_expired_locked(&mut g, now)
    }

    #[cfg(test)]
    pub fn queued_count_for(&self, recipient: &RoutingId) -> usize {
        let g = self.inner.lock().expect("relay state lock");
        g.queues.get(recipient).map_or(0, VecDeque::len)
    }

    fn evict_expired_locked(g: &mut InnerState, now: u64) -> usize {
        let mut removed = 0usize;
        g.queues.retain(|_, q| {
            let before = q.len();
            q.retain(|e| e.packet.expires_at > now);
            removed += before - q.len();
            !q.is_empty()
        });
        g.total_queued = g.total_queued.saturating_sub(removed);
        removed
    }
}
