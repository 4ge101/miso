//! Sans-I/O client state machine for MISO's accountless internet relay transport.
//!
//! Responsibilities:
//! - Challenge-response authentication proving ownership of `routing_id` via Ed25519
//!   (no accounts, passwords, phone numbers, or emails).
//! - Submitting end-to-end encrypted `MeshPacket` envelopes to the relay.
//! - Receiving queued/live encrypted envelopes, deduplicating them against `Store::seen`,
//!   decrypting via `messages::try_receive`, and acknowledging deletion on the relay.
//! - Ephemeral contact online-presence queries.
//! - Flushing undelivered local packets automatically upon reconnection.

use std::collections::BTreeSet;

use crate::identity::{routing_id_for_ed25519, Identity, RoutingId};
use crate::messages::{self, OpenOutcome};
use crate::protocol::{
    self, MeshPacket, PacketId, RelayClientMsg, RelayServerMsg, MAX_PRESENCE_QUERY, MAX_RELAY_FRAME,
};
use crate::storage::{Status, Store};

const PRESENCE_REFRESH_SECS: u64 = 25;
const PING_INTERVAL_SECS: u64 = 30;
const MAX_FLUSH_BATCH: usize = 64;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum InternetStatus {
    Disconnected,
    Connecting,
    Authenticating,
    Connected,
    Error(String),
}

impl InternetStatus {
    pub fn is_connected(&self) -> bool {
        matches!(self, InternetStatus::Connected)
    }
}

/// Actions emitted by `InternetClient` for the platform WebSocket layer and unified transport manager.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum InternetAction {
    /// Send a binary WebSocket frame to the configured relay server.
    SendFrame(Vec<u8>),
    /// Close the current WebSocket connection (e.g., auth/protocol error).
    CloseSocket,
    /// Relay connection status changed.
    StatusChanged,
    /// Ephemeral contact online-presence set changed.
    PresenceChanged,
    /// A new message was decrypted and persisted to local storage.
    MessageReceived {
        contact_ed25519: [u8; 32],
        message_id: PacketId,
    },
    /// Outgoing message(s) received an end-to-end authenticated delivery receipt.
    MessagesDelivered { ids: Vec<PacketId> },
    /// Conversation list or message status changed.
    ConversationsChanged,
    /// A newly created encrypted delivery receipt ready for cross-transport dispatch.
    OutboundReceipt(MeshPacket),
}

pub struct InternetClient {
    status: InternetStatus,
    in_flight: BTreeSet<PacketId>,
    online_routing_ids: BTreeSet<RoutingId>,
    last_presence_query: u64,
    last_ping: u64,
    last_pong: u64,
    last_queued_on_connect: u32,
}

impl Default for InternetClient {
    fn default() -> Self {
        Self::new()
    }
}

impl InternetClient {
    pub fn new() -> Self {
        Self {
            status: InternetStatus::Disconnected,
            in_flight: BTreeSet::new(),
            online_routing_ids: BTreeSet::new(),
            last_presence_query: 0,
            last_ping: 0,
            last_pong: 0,
            last_queued_on_connect: 0,
        }
    }

    pub fn status(&self) -> &InternetStatus {
        &self.status
    }

    pub fn is_connected(&self) -> bool {
        self.status.is_connected()
    }

    pub fn is_contact_online(&self, ed25519: &[u8; 32]) -> bool {
        if !self.is_connected() {
            return false;
        }
        let rid = routing_id_for_ed25519(ed25519);
        self.online_routing_ids.contains(&rid)
    }

    pub fn online_count(&self) -> usize {
        if !self.is_connected() {
            return 0;
        }
        self.online_routing_ids.len()
    }

    pub fn last_queued_on_connect(&self) -> u32 {
        self.last_queued_on_connect
    }

    pub fn on_connecting(&mut self) -> Vec<InternetAction> {
        self.in_flight.clear();
        if self.status != InternetStatus::Connecting {
            self.status = InternetStatus::Connecting;
            vec![InternetAction::StatusChanged]
        } else {
            Vec::new()
        }
    }

    /// Called when the underlying TLS WebSocket handshake succeeds and awaits the server's `Challenge`.
    pub fn on_socket_open(&mut self) -> Vec<InternetAction> {
        self.in_flight.clear();
        self.status = InternetStatus::Authenticating;
        vec![InternetAction::StatusChanged]
    }

    /// Called when the WebSocket closes or fails. Clears in-flight tracking so pending packets
    /// are automatically re-sent once connectivity returns.
    pub fn on_disconnected(&mut self, error: Option<String>) -> Vec<InternetAction> {
        self.in_flight.clear();
        let had_presence = !self.online_routing_ids.is_empty();
        self.online_routing_ids.clear();
        self.status = match error {
            Some(msg) if !msg.trim().is_empty() => InternetStatus::Error(msg),
            _ => InternetStatus::Disconnected,
        };
        let mut actions = vec![InternetAction::StatusChanged];
        if had_presence {
            actions.push(InternetAction::PresenceChanged);
        }
        actions
    }

    /// Processes an incoming binary WebSocket frame from the relay server.
    pub fn on_binary_frame(
        &mut self,
        bytes: &[u8],
        identity: &mut Identity,
        store: &Store,
        local_nickname: &str,
        now: u64,
    ) -> Vec<InternetAction> {
        if bytes.is_empty() || bytes.len() > MAX_RELAY_FRAME {
            return vec![InternetAction::CloseSocket];
        }
        let Ok(msg) = protocol::decode::<RelayServerMsg>(bytes) else {
            return vec![InternetAction::CloseSocket];
        };

        let mut actions = Vec::new();
        match msg {
            RelayServerMsg::Challenge { nonce, .. } => {
                let signature = identity.sign_relay_auth(&nonce);
                let reply = RelayClientMsg::Auth {
                    ed25519: identity.ed25519(),
                    signature,
                };
                self.status = InternetStatus::Authenticating;
                actions.push(InternetAction::SendFrame(protocol::encode(&reply)));
                actions.push(InternetAction::StatusChanged);
            }
            RelayServerMsg::AuthOk {
                routing_id,
                queued_count,
            } => {
                if routing_id != identity.routing_id() {
                    self.status = InternetStatus::Error("Relay routing mismatch".into());
                    actions.push(InternetAction::StatusChanged);
                    actions.push(InternetAction::CloseSocket);
                    return actions;
                }
                self.status = InternetStatus::Connected;
                self.last_queued_on_connect = queued_count;
                self.last_ping = now;
                self.last_pong = now;
                actions.push(InternetAction::StatusChanged);
                self.flush_pending_into(store, now, &mut actions);
                self.query_presence_into(store, now, &mut actions);
            }
            RelayServerMsg::AuthError { reason } => {
                self.status = InternetStatus::Error(reason);
                actions.push(InternetAction::StatusChanged);
                actions.push(InternetAction::CloseSocket);
            }
            RelayServerMsg::SendAck {
                packet_id,
                accepted,
                recipient_online,
            } => {
                self.in_flight.remove(&packet_id);
                if accepted {
                    if let Ok(Some(route)) = store.packet_route(&packet_id) {
                        let _ = store.mark_packet_relay_acked(&packet_id);
                        if recipient_online {
                            if self.online_routing_ids.insert(route.routing_id) {
                                actions.push(InternetAction::PresenceChanged);
                            }
                        } else if self.online_routing_ids.remove(&route.routing_id) {
                            actions.push(InternetAction::PresenceChanged);
                        }
                    }
                    if mark_outgoing_sent(store, &packet_id) {
                        actions.push(InternetAction::ConversationsChanged);
                    }
                }
            }
            RelayServerMsg::Deliver { packet } => {
                // Always acknowledge receipt to the relay so it deletes the temporary ciphertext.
                let ack = RelayClientMsg::AckDelivery {
                    packet_id: packet.id,
                };
                actions.push(InternetAction::SendFrame(protocol::encode(&ack)));

                if !packet.is_acceptable(now) {
                    return actions;
                }
                // Cross-transport deduplication: if already received via Bluetooth or earlier retry, ignore.
                if !matches!(store.mark_seen(&packet.id, packet.expires_at), Ok(true)) {
                    return actions;
                }

                if let Ok(OpenOutcome::ForUs {
                    message,
                    receipt_packet,
                    delivered_ids,
                    conversation_updated,
                }) = messages::try_receive(identity, store, local_nickname, &packet, now)
                {
                    if let Some(m) = message {
                        actions.push(InternetAction::MessageReceived {
                            contact_ed25519: m.contact,
                            message_id: m.id,
                        });
                        actions.push(InternetAction::ConversationsChanged);
                    } else if conversation_updated {
                        actions.push(InternetAction::ConversationsChanged);
                    }
                    if !delivered_ids.is_empty() {
                        actions.push(InternetAction::MessagesDelivered { ids: delivered_ids });
                        actions.push(InternetAction::ConversationsChanged);
                    }
                    if let Some(rp) = receipt_packet {
                        if let Ok(Some(route)) = store.packet_route(&rp.id) {
                            if let Some(frame) = self.encode_send(route.routing_id, rp.clone()) {
                                actions.push(InternetAction::SendFrame(frame));
                            }
                        }
                        actions.push(InternetAction::OutboundReceipt(rp));
                    }
                }
            }
            RelayServerMsg::Presence { online_routing_ids } => {
                let next: BTreeSet<RoutingId> = online_routing_ids.into_iter().collect();
                if next != self.online_routing_ids {
                    self.online_routing_ids = next;
                    actions.push(InternetAction::PresenceChanged);
                }
            }
            RelayServerMsg::Pong { .. } => {
                self.last_pong = now;
            }
            RelayServerMsg::Error { reason, .. } => {
                if !self.is_connected() {
                    self.status = InternetStatus::Error(reason);
                    actions.push(InternetAction::StatusChanged);
                }
            }
        }
        actions
    }

    /// Immediately queues an outbound encrypted packet onto the active internet relay connection.
    pub fn send_packet(&mut self, recipient_routing_id: RoutingId, packet: MeshPacket) -> Vec<InternetAction> {
        if let Some(frame) = self.encode_send(recipient_routing_id, packet) {
            vec![InternetAction::SendFrame(frame)]
        } else {
            Vec::new()
        }
    }

    fn encode_send(&mut self, recipient_routing_id: RoutingId, packet: MeshPacket) -> Option<Vec<u8>> {
        if !self.is_connected() || self.in_flight.contains(&packet.id) {
            return None;
        }
        self.in_flight.insert(packet.id);
        let msg = RelayClientMsg::Send {
            recipient_routing_id,
            packet,
        };
        Some(protocol::encode(&msg))
    }

    /// Flushes all local unexpired, non-relay-acked own packets over the internet relay.
    pub fn flush_pending(&mut self, store: &Store, now: u64) -> Vec<InternetAction> {
        let mut actions = Vec::new();
        self.flush_pending_into(store, now, &mut actions);
        actions
    }

    fn flush_pending_into(&mut self, store: &Store, now: u64, actions: &mut Vec<InternetAction>) {
        if !self.is_connected() {
            return;
        }
        let Ok(pending) = store.pending_internet_packets(now) else {
            return;
        };
        for (pid, route, raw) in pending.into_iter().take(MAX_FLUSH_BATCH) {
            if self.in_flight.contains(&pid) {
                continue;
            }
            let Ok(pkt) = protocol::decode::<MeshPacket>(&raw) else {
                continue;
            };
            if let Some(frame) = self.encode_send(route.routing_id, pkt) {
                actions.push(InternetAction::SendFrame(frame));
            }
        }
    }

    /// Queries ephemeral online presence for all non-blocked contacts.
    pub fn query_presence(&mut self, store: &Store, now: u64) -> Vec<InternetAction> {
        let mut actions = Vec::new();
        self.query_presence_into(store, now, &mut actions);
        actions
    }

    fn query_presence_into(&mut self, store: &Store, now: u64, actions: &mut Vec<InternetAction>) {
        if !self.is_connected() {
            return;
        }
        let Ok(contacts) = store.contacts() else {
            return;
        };
        let routing_ids: Vec<RoutingId> = contacts
            .into_iter()
            .filter(|c| !c.blocked)
            .take(MAX_PRESENCE_QUERY)
            .map(|c| routing_id_for_ed25519(&c.bundle.ed25519))
            .collect();
        self.last_presence_query = now;
        if !routing_ids.is_empty() {
            let msg = RelayClientMsg::QueryPresence { routing_ids };
            actions.push(InternetAction::SendFrame(protocol::encode(&msg)));
        }
    }

    /// Periodic maintenance on an active relay connection: keepalive ping, presence refresh, queue flush.
    pub fn tick(&mut self, store: &Store, now: u64) -> Vec<InternetAction> {
        if !self.is_connected() {
            return Vec::new();
        }
        let mut actions = Vec::new();
        self.flush_pending_into(store, now, &mut actions);
        if now.saturating_sub(self.last_presence_query) >= PRESENCE_REFRESH_SECS {
            self.query_presence_into(store, now, &mut actions);
        }
        if now.saturating_sub(self.last_ping) >= PING_INTERVAL_SECS {
            self.last_ping = now;
            actions.push(InternetAction::SendFrame(protocol::encode(
                &RelayClientMsg::Ping { ts: now },
            )));
        }
        actions
    }
}

fn mark_outgoing_sent(store: &Store, id: &PacketId) -> bool {
    if let Ok(Some(mut msg)) = store.message(id) {
        if msg.outgoing && msg.status == Status::Pending {
            msg.status = Status::Sent;
            if store.update_message(&msg).is_ok() {
                return true;
            }
        }
    }
    false
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::crypto;
    use crate::identity::verify_relay_auth;
    use crate::messages::{send_text, upsert_contact};
    use crate::storage::tests::temp_db;

    #[test]
    fn challenge_response_auth_and_e2e_internet_delivery_with_dedup() {
        let now = 5_000_000;
        let mut alice_id = Identity::generate(now);
        let mut bob_id = Identity::generate(now);
        let alice_store = Store::open(temp_db(), &crypto::random_bytes::<32>()).unwrap();
        let bob_store = Store::open(temp_db(), &crypto::random_bytes::<32>()).unwrap();

        upsert_contact(
            &alice_store,
            &alice_id.ed25519(),
            bob_id.bundle(),
            "Bob",
            true,
            now,
        )
        .unwrap();
        upsert_contact(
            &bob_store,
            &bob_id.ed25519(),
            alice_id.bundle(),
            "Alice",
            true,
            now,
        )
        .unwrap();

        // Alice composes a message while disconnected from the internet relay.
        let (sent_msg, _pkt) = send_text(
            &alice_id,
            &alice_store,
            "Alice",
            &bob_id.ed25519(),
            "hello across the globe",
            now,
        )
        .unwrap();
        assert_eq!(sent_msg.status, Status::Pending);

        // Alice connects and completes Ed25519 challenge-response authentication.
        let mut alice_net = InternetClient::new();
        alice_net.on_socket_open();
        let nonce: [u8; 32] = crypto::random_bytes();
        let auth_actions = alice_net.on_binary_frame(
            &protocol::encode(&RelayServerMsg::Challenge {
                nonce,
                server_time: now,
            }),
            &mut alice_id,
            &alice_store,
            "Alice",
            now,
        );
        let auth_frame = auth_actions
            .iter()
            .find_map(|a| match a {
                InternetAction::SendFrame(f) => Some(f.clone()),
                _ => None,
            })
            .expect("auth frame");
        let RelayClientMsg::Auth { ed25519, signature } = protocol::decode(&auth_frame).unwrap()
        else {
            panic!("expected Auth");
        };
        assert!(verify_relay_auth(&ed25519, &nonce, &signature));

        // Relay confirms AuthOk -> Alice automatically flushes her queued message!
        let ok_actions = alice_net.on_binary_frame(
            &protocol::encode(&RelayServerMsg::AuthOk {
                routing_id: alice_id.routing_id(),
                queued_count: 0,
            }),
            &mut alice_id,
            &alice_store,
            "Alice",
            now + 1,
        );
        assert!(alice_net.is_connected());

        let send_pkt = ok_actions
            .iter()
            .find_map(|a| match a {
                InternetAction::SendFrame(f) => match protocol::decode::<RelayClientMsg>(f).ok()? {
                    RelayClientMsg::Send {
                        recipient_routing_id,
                        packet,
                    } => {
                        assert_eq!(recipient_routing_id, bob_id.routing_id());
                        Some(packet)
                    }
                    _ => None,
                },
                _ => None,
            })
            .expect("queued packet flushed on AuthOk");

        // Relay sends SendAck -> Alice's message transitions Pending -> Sent.
        alice_net.on_binary_frame(
            &protocol::encode(&RelayServerMsg::SendAck {
                packet_id: send_pkt.id,
                accepted: true,
                recipient_online: false,
            }),
            &mut alice_id,
            &alice_store,
            "Alice",
            now + 2,
        );
        assert_eq!(
            alice_store.message(&sent_msg.id).unwrap().unwrap().status,
            Status::Sent
        );

        // Bob connects later and receives the queued envelope from the relay.
        let mut bob_net = InternetClient::new();
        bob_net.on_socket_open();
        bob_net.on_binary_frame(
            &protocol::encode(&RelayServerMsg::AuthOk {
                routing_id: bob_id.routing_id(),
                queued_count: 1,
            }),
            &mut bob_id,
            &bob_store,
            "Bob",
            now + 10,
        );

        let deliver_actions = bob_net.on_binary_frame(
            &protocol::encode(&RelayServerMsg::Deliver {
                packet: send_pkt.clone(),
            }),
            &mut bob_id,
            &bob_store,
            "Bob",
            now + 11,
        );

        // Bob decrypted the message and emitted both AckDelivery and an E2E Receipt packet.
        let bob_msgs = bob_store.messages(&alice_id.ed25519(), 10).unwrap();
        assert_eq!(bob_msgs.len(), 1);
        assert_eq!(bob_msgs[0].text, "hello across the globe");

        let receipt_pkt = deliver_actions
            .iter()
            .find_map(|a| match a {
                InternetAction::OutboundReceipt(p) => Some(p.clone()),
                _ => None,
            })
            .expect("receipt emitted");

        // Redelivering the exact same packet does NOT duplicate the message!
        bob_net.on_binary_frame(
            &protocol::encode(&RelayServerMsg::Deliver { packet: send_pkt }),
            &mut bob_id,
            &bob_store,
            "Bob",
            now + 12,
        );
        assert_eq!(bob_store.messages(&alice_id.ed25519(), 10).unwrap().len(), 1);

        // Relay delivers Bob's encrypted receipt to Alice -> Alice marks Delivered!
        alice_net.on_binary_frame(
            &protocol::encode(&RelayServerMsg::Deliver {
                packet: receipt_pkt,
            }),
            &mut alice_id,
            &alice_store,
            "Alice",
            now + 13,
        );
        assert_eq!(
            alice_store.message(&sent_msg.id).unwrap().unwrap().status,
            Status::Delivered
        );
    }
}
