//! Application-level Bluetooth mesh router, link manager, and store-and-forward cache.
//!
//! Each active BLE GATT connection gets a `LinkState` running a Noise_NN link
//! cipher and a length-prefixed `FrameReader`. Above that, nodes exchange
//! `LinkMsg` frames (`Hello`, `Inventory`, `Want`, `Packet`).
//!
//! Store-and-forward packets are persisted in SQLite (`Store`) so they survive
//! disconnects and app restarts. Relays only ever inspect `(id, ttl, expires_at)`
//! and forward the opaque HPKE-sealed payload.

use std::collections::BTreeMap;

use crate::crypto;
use crate::identity::{Identity, SignedBundle};
use crate::messages::{self, OpenOutcome};
use crate::protocol::{
    self, Announce, FrameReader, LinkCipher, LinkMsg, MeshPacket, PacketId, CLOCK_SKEW,
    MAX_IDS_PER_MSG,
};
use crate::storage::{Status, Store};

/// Rotating BLE advertisement identifier lifetime (seconds).
pub const DISCOVERY_ROTATION_SECS: u64 = 15 * 60;
/// Periodic inventory re-sync interval on open links (seconds).
const SYNC_INTERVAL_SECS: u64 = 30;
/// Maximum relayed (non-own) packets stored on this device.
const MAX_RELAY_PACKETS: usize = 128;
/// Maximum total bytes of relayed packets stored on this device.
const MAX_RELAY_BYTES: usize = 512 * 1024;
/// Per-link packet ingress rate limit (packets per 60-second window).
const RATE_WINDOW_SECS: u64 = 60;
const MAX_PACKETS_PER_WINDOW: u32 = 60;
const MIN_BLE_CHUNK: usize = 20;
const MAX_BLE_CHUNK: usize = 512;

/// Actions emitted by the mesh router for the Android BLE layer and UI.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MeshAction {
    /// Send these MTU-sized byte chunks sequentially over the GATT link.
    SendChunks { link_id: u64, chunks: Vec<Vec<u8>> },
    /// Close the link (protocol violation, auth failure, or flooding).
    Disconnect { link_id: u64 },
    /// A new message was decrypted and saved to storage.
    MessageReceived {
        contact_ed25519: [u8; 32],
        message_id: PacketId,
    },
    /// Outgoing message(s) received a delivery confirmation.
    MessagesDelivered { ids: Vec<PacketId> },
    /// Nearby peer list or connection state changed.
    PeersChanged,
    /// Conversation list or message state changed.
    ConversationsChanged,
}

#[derive(Debug, Clone)]
pub struct ConnectedPeer {
    pub link_id: u64,
    pub discovery_id: Option<[u8; 8]>,
    pub bundle: Option<SignedBundle>,
    pub nickname: String,
    pub handshake_complete: bool,
}

struct LinkState {
    mtu_chunk: usize,
    cipher: LinkCipher,
    reader: FrameReader,
    peer_discovery_id: Option<[u8; 8]>,
    peer_bundle: Option<SignedBundle>,
    peer_nickname: String,
    rate_window_start: u64,
    rate_count: u32,
    sent_hello: bool,
    last_sync: u64,
}

pub struct MeshRouter {
    discovery_id: [u8; 8],
    discovery_rotated_at: u64,
    discoverable: bool,
    links: BTreeMap<u64, LinkState>,
}

impl MeshRouter {
    pub fn new(now: u64) -> Self {
        Self {
            discovery_id: crypto::random_bytes(),
            discovery_rotated_at: now,
            discoverable: true,
            links: BTreeMap::new(),
        }
    }

    /// Current 8-byte rotating identifier for BLE service data advertisements.
    /// Contains zero long-term identity bits.
    pub fn discovery_id(&self) -> [u8; 8] {
        self.discovery_id
    }

    pub fn is_discoverable(&self) -> bool {
        self.discoverable
    }

    pub fn set_discoverable(&mut self, enabled: bool) {
        self.discoverable = enabled;
    }

    pub fn connected_peers(&self) -> Vec<ConnectedPeer> {
        self.links
            .iter()
            .map(|(&link_id, l)| ConnectedPeer {
                link_id,
                discovery_id: l.peer_discovery_id,
                bundle: l.peer_bundle.clone(),
                nickname: l.peer_nickname.clone(),
                handshake_complete: l.cipher.is_ready(),
            })
            .collect()
    }

    pub fn link_count(&self) -> usize {
        self.links.len()
    }

    /// Registers a newly opened BLE GATT link.
    /// `initiator` is true for the GATT client (central) and false for the GATT server (peripheral).
    pub fn on_link_connected(
        &mut self,
        link_id: u64,
        initiator: bool,
        mtu_payload: usize,
        now: u64,
    ) -> Vec<MeshAction> {
        let mut actions = Vec::new();
        let mut link = LinkState {
            mtu_chunk: mtu_payload.clamp(MIN_BLE_CHUNK, MAX_BLE_CHUNK),
            cipher: LinkCipher::new(initiator),
            reader: FrameReader::default(),
            peer_discovery_id: None,
            peer_bundle: None,
            peer_nickname: String::new(),
            rate_window_start: now,
            rate_count: 0,
            sent_hello: false,
            last_sync: now,
        };

        if let Ok(Some(hs)) = link.cipher.write_handshake() {
            actions.push(MeshAction::SendChunks {
                link_id,
                chunks: protocol::encode_frame(&hs, link.mtu_chunk),
            });
        }

        self.links.insert(link_id, link);
        actions.push(MeshAction::PeersChanged);
        actions
    }

    pub fn on_link_mtu_changed(&mut self, link_id: u64, mtu_payload: usize) {
        if let Some(link) = self.links.get_mut(&link_id) {
            link.mtu_chunk = mtu_payload.clamp(MIN_BLE_CHUNK, MAX_BLE_CHUNK);
        }
    }

    pub fn on_link_disconnected(&mut self, link_id: u64) -> Vec<MeshAction> {
        if self.links.remove(&link_id).is_some() {
            vec![MeshAction::PeersChanged]
        } else {
            Vec::new()
        }
    }

    /// Feeds raw bytes received from a BLE GATT characteristic into the link state machine.
    pub fn on_link_bytes(
        &mut self,
        link_id: u64,
        bytes: &[u8],
        identity: &mut Identity,
        store: &Store,
        local_nickname: &str,
        now: u64,
    ) -> Vec<MeshAction> {
        let mut actions = Vec::new();
        let frames = {
            let Some(link) = self.links.get_mut(&link_id) else {
                return actions;
            };
            match link.reader.push(bytes) {
                Ok(f) => f,
                Err(_) => {
                    self.links.remove(&link_id);
                    return vec![MeshAction::Disconnect { link_id }, MeshAction::PeersChanged];
                }
            }
        };

        for frame in frames {
            let is_ready = match self.links.get(&link_id) {
                Some(l) => l.cipher.is_ready(),
                None => break,
            };

            if !is_ready {
                let mut became_ready = false;
                let hs_result = {
                    let link = self.links.get_mut(&link_id).expect("checked");
                    let res = link.cipher.read_handshake(&frame);
                    if res.is_ok() {
                        if let Ok(Some(reply)) = link.cipher.write_handshake() {
                            actions.push(MeshAction::SendChunks {
                                link_id,
                                chunks: protocol::encode_frame(&reply, link.mtu_chunk),
                            });
                        }
                        became_ready = link.cipher.is_ready();
                    }
                    res
                };
                if hs_result.is_err() {
                    self.links.remove(&link_id);
                    actions.push(MeshAction::Disconnect { link_id });
                    actions.push(MeshAction::PeersChanged);
                    break;
                }
                if became_ready {
                    self.send_initial_sync(
                        link_id,
                        identity,
                        store,
                        local_nickname,
                        now,
                        &mut actions,
                    );
                    actions.push(MeshAction::PeersChanged);
                }
                continue;
            }

            let decrypted = {
                let Some(link) = self.links.get_mut(&link_id) else {
                    break;
                };
                link.cipher.decrypt(&frame)
            };
            let Ok(plain) = decrypted else {
                self.links.remove(&link_id);
                actions.push(MeshAction::Disconnect { link_id });
                actions.push(MeshAction::PeersChanged);
                break;
            };

            let Ok(msg) = protocol::decode::<LinkMsg>(&plain) else {
                self.links.remove(&link_id);
                actions.push(MeshAction::Disconnect { link_id });
                actions.push(MeshAction::PeersChanged);
                break;
            };

            self.handle_link_msg(
                link_id,
                msg,
                identity,
                store,
                local_nickname,
                now,
                &mut actions,
            );
        }

        actions
    }

    fn send_initial_sync(
        &mut self,
        link_id: u64,
        identity: &Identity,
        store: &Store,
        local_nickname: &str,
        now: u64,
        actions: &mut Vec<MeshAction>,
    ) {
        let announce = self.discoverable.then(|| Announce {
            bundle: identity.bundle(),
            nickname: protocol::sanitize_nickname(local_nickname),
        });
        let hello = LinkMsg::Hello {
            discovery_id: self.discovery_id,
            announce,
        };
        if let Some(act) = self.send_msg(link_id, &hello) {
            actions.push(act);
        }
        if let Some(link) = self.links.get_mut(&link_id) {
            link.sent_hello = true;
            link.last_sync = now;
        }
        self.send_inventory(link_id, store, now, actions);
    }

    fn send_inventory(
        &mut self,
        link_id: u64,
        store: &Store,
        now: u64,
        actions: &mut Vec<MeshAction>,
    ) {
        let Ok(mut index) = store.packet_index() else {
            return;
        };
        // Prioritise own packets first, then packets with earliest expiry.
        index.retain(|p| p.expires_at > now);
        index.sort_by_key(|p| (!p.own, p.expires_at));
        let ids: Vec<PacketId> = index
            .into_iter()
            .take(MAX_IDS_PER_MSG)
            .map(|p| p.id)
            .collect();
        if !ids.is_empty() {
            if let Some(act) = self.send_msg(link_id, &LinkMsg::Inventory { ids }) {
                actions.push(act);
            }
        }
    }

    fn send_msg(&mut self, link_id: u64, msg: &LinkMsg) -> Option<MeshAction> {
        let link = self.links.get_mut(&link_id)?;
        if !link.cipher.is_ready() {
            return None;
        }
        let plain = protocol::encode(msg);
        let ct = link.cipher.encrypt(&plain).ok()?;
        let chunks = protocol::encode_frame(&ct, link.mtu_chunk);
        Some(MeshAction::SendChunks { link_id, chunks })
    }

    #[allow(clippy::too_many_arguments)]
    fn handle_link_msg(
        &mut self,
        link_id: u64,
        msg: LinkMsg,
        identity: &mut Identity,
        store: &Store,
        local_nickname: &str,
        now: u64,
        actions: &mut Vec<MeshAction>,
    ) {
        match msg {
            LinkMsg::Hello {
                discovery_id,
                announce,
            } => {
                if let Some(link) = self.links.get_mut(&link_id) {
                    link.peer_discovery_id = Some(discovery_id);
                    if let Some(ann) = announce {
                        if ann.bundle.verify() && ann.bundle.ed25519 != identity.ed25519() {
                            link.peer_bundle = Some(ann.bundle);
                            link.peer_nickname = protocol::sanitize_nickname(&ann.nickname);
                        }
                    }
                }
                actions.push(MeshAction::PeersChanged);
            }
            LinkMsg::Inventory { ids } => {
                let mut wanted = Vec::new();
                for id in ids.into_iter().take(MAX_IDS_PER_MSG) {
                    if matches!(store.is_seen(&id), Ok(false)) {
                        wanted.push(id);
                    }
                }
                if !wanted.is_empty() {
                    if let Some(act) = self.send_msg(link_id, &LinkMsg::Want { ids: wanted }) {
                        actions.push(act);
                    }
                }
            }
            LinkMsg::Want { ids } => {
                let mut sent_any_own = false;
                for id in ids.into_iter().take(MAX_IDS_PER_MSG) {
                    let Ok(Some(raw)) = store.packet(&id) else {
                        continue;
                    };
                    let Ok(pkt) = protocol::decode::<MeshPacket>(&raw) else {
                        continue;
                    };
                    if pkt.expires_at <= now {
                        continue;
                    }
                    if let Some(act) = self.send_msg(link_id, &LinkMsg::Packet(pkt)) {
                        actions.push(act);
                        if mark_outgoing_sent(store, &id) {
                            sent_any_own = true;
                        }
                    }
                }
                if sent_any_own {
                    actions.push(MeshAction::ConversationsChanged);
                }
            }
            LinkMsg::Packet(pkt) => {
                // Per-link rate limit.
                if let Some(link) = self.links.get_mut(&link_id) {
                    if now.saturating_sub(link.rate_window_start) >= RATE_WINDOW_SECS {
                        link.rate_window_start = now;
                        link.rate_count = 0;
                    }
                    link.rate_count = link.rate_count.saturating_add(1);
                    if link.rate_count > MAX_PACKETS_PER_WINDOW {
                        self.links.remove(&link_id);
                        actions.push(MeshAction::Disconnect { link_id });
                        actions.push(MeshAction::PeersChanged);
                        return;
                    }
                }

                if !pkt.is_acceptable(now) {
                    return;
                }
                // Duplicate detection.
                if !matches!(store.mark_seen(&pkt.id, pkt.expires_at), Ok(true)) {
                    return;
                }

                match messages::try_receive(identity, store, local_nickname, &pkt, now) {
                    Ok(OpenOutcome::ForUs {
                        message,
                        receipt_packet,
                        delivered_ids,
                        conversation_updated,
                    }) => {
                        if let Some(m) = message {
                            actions.push(MeshAction::MessageReceived {
                                contact_ed25519: m.contact,
                                message_id: m.id,
                            });
                            actions.push(MeshAction::ConversationsChanged);
                        } else if conversation_updated {
                            actions.push(MeshAction::ConversationsChanged);
                        }
                        if !delivered_ids.is_empty() {
                            actions.push(MeshAction::MessagesDelivered { ids: delivered_ids });
                            actions.push(MeshAction::ConversationsChanged);
                        }
                        if let Some(rp) = receipt_packet {
                            self.broadcast_packet(&rp, None, store, actions);
                        }
                    }
                    Ok(OpenOutcome::Blocked | OpenOutcome::InvalidInner) => {
                        // Addressed to us (or tampered): do not relay.
                    }
                    Ok(OpenOutcome::NotForUs) => {
                        // Multi-hop relay: decrement TTL, store for offline devices, and forward.
                        if pkt.ttl <= 1 {
                            return;
                        }
                        let mut relayed = pkt;
                        relayed.ttl -= 1;
                        store_relay_packet(store, &relayed, now);
                        self.broadcast_packet(&relayed, Some(link_id), store, actions);
                    }
                    Err(_) => {}
                }
            }
        }
    }

    /// Broadcasts a newly created local packet to all connected, ready links.
    pub fn broadcast_local_packet(&mut self, pkt: &MeshPacket, store: &Store) -> Vec<MeshAction> {
        let mut actions = Vec::new();
        self.broadcast_packet(pkt, None, store, &mut actions);
        actions
    }

    fn broadcast_packet(
        &mut self,
        pkt: &MeshPacket,
        exclude_link: Option<u64>,
        store: &Store,
        actions: &mut Vec<MeshAction>,
    ) {
        let link_ids: Vec<u64> = self
            .links
            .iter()
            .filter(|(&id, l)| Some(id) != exclude_link && l.cipher.is_ready())
            .map(|(&id, _)| id)
            .collect();
        let mut handed_off = false;
        for lid in link_ids {
            if let Some(act) = self.send_msg(lid, &LinkMsg::Packet(pkt.clone())) {
                actions.push(act);
                handed_off = true;
            }
        }
        if handed_off && mark_outgoing_sent(store, &pkt.id) {
            actions.push(MeshAction::ConversationsChanged);
        }
    }

    /// Periodic maintenance: rotates discovery ID & prekey, prunes expired packets,
    /// marks expired outgoing messages as failed, and re-syncs inventory on active links.
    pub fn tick(&mut self, identity: &mut Identity, store: &Store, now: u64) -> Vec<MeshAction> {
        let mut actions = Vec::new();

        if now.saturating_sub(self.discovery_rotated_at) >= DISCOVERY_ROTATION_SECS {
            self.discovery_id = crypto::random_bytes();
            self.discovery_rotated_at = now;
        }

        if identity.rotate_prekey_if_due(now) {
            let _ = store.put_secret("identity", &identity.to_secret_bytes());
        }

        let seen_cutoff = now.saturating_sub(CLOCK_SKEW);
        if let Ok(expired_own) = store.prune(seen_cutoff, now) {
            let mut changed = false;
            for id in expired_own {
                if let Ok(Some(mut msg)) = store.message(&id) {
                    if msg.outgoing && matches!(msg.status, Status::Pending | Status::Sent) {
                        msg.status = Status::Failed;
                        let _ = store.update_message(&msg);
                        changed = true;
                    }
                }
            }
            if changed {
                actions.push(MeshAction::ConversationsChanged);
            }
        }

        // Re-sync inventories on idle links so store-and-forward converges.
        let due_links: Vec<u64> = self
            .links
            .iter()
            .filter(|(_, l)| {
                l.cipher.is_ready() && now.saturating_sub(l.last_sync) >= SYNC_INTERVAL_SECS
            })
            .map(|(&id, _)| id)
            .collect();
        for lid in due_links {
            if let Some(l) = self.links.get_mut(&lid) {
                l.last_sync = now;
            }
            self.send_inventory(lid, store, now, &mut actions);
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

fn store_relay_packet(store: &Store, pkt: &MeshPacket, now: u64) {
    let raw = protocol::encode(pkt);
    let Ok(mut index) = store.packet_index() else {
        return;
    };
    let mut relay_entries: Vec<_> = index
        .drain(..)
        .filter(|p| !p.own && p.expires_at > now)
        .collect();
    relay_entries.sort_by_key(|p| p.expires_at);

    let mut relay_count = relay_entries.len();
    let mut relay_bytes: usize = relay_entries.iter().map(|p| p.size).sum();

    for old in relay_entries {
        if relay_count < MAX_RELAY_PACKETS && relay_bytes + raw.len() <= MAX_RELAY_BYTES {
            break;
        }
        let _ = store.delete_packet(&old.id);
        relay_count = relay_count.saturating_sub(1);
        relay_bytes = relay_bytes.saturating_sub(old.size);
    }

    let _ = store.put_packet(&pkt.id, pkt.expires_at, false, &raw);
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::messages::{send_text, upsert_contact};
    use crate::storage::tests::temp_db;

    struct Node {
        name: String,
        id: Identity,
        store: Store,
        mesh: MeshRouter,
    }

    impl Node {
        fn new(name: &str, now: u64) -> Self {
            Self {
                name: name.into(),
                id: Identity::generate(now),
                store: Store::open(temp_db(), &crypto::random_bytes::<32>()).unwrap(),
                mesh: MeshRouter::new(now),
            }
        }

        fn add(&self, other: &Node, now: u64) {
            upsert_contact(
                &self.store,
                &self.id.ed25519(),
                other.id.bundle(),
                &other.name,
                false,
                now,
            )
            .unwrap();
        }
    }

    /// Simulates a full bidirectional BLE link between two nodes with small 23-byte ATT chunks
    /// until no more chunks are queued.
    fn pump_link(
        a: &mut Node,
        a_link: u64,
        b: &mut Node,
        b_link: u64,
        initial: Vec<MeshAction>,
        now: u64,
    ) {
        let mut to_b: Vec<Vec<u8>> = Vec::new();
        let mut to_a: Vec<Vec<u8>> = Vec::new();
        for act in initial {
            if let MeshAction::SendChunks { link_id, chunks } = act {
                if link_id == a_link {
                    to_b.extend(chunks);
                } else if link_id == b_link {
                    to_a.extend(chunks);
                }
            }
        }
        for _ in 0..64 {
            if to_b.is_empty() && to_a.is_empty() {
                break;
            }
            for chunk in std::mem::take(&mut to_b) {
                for act in b
                    .mesh
                    .on_link_bytes(b_link, &chunk, &mut b.id, &b.store, &b.name, now)
                {
                    if let MeshAction::SendChunks { link_id, chunks } = act {
                        if link_id == b_link {
                            to_a.extend(chunks);
                        }
                    }
                }
            }
            for chunk in std::mem::take(&mut to_a) {
                for act in a
                    .mesh
                    .on_link_bytes(a_link, &chunk, &mut a.id, &a.store, &a.name, now)
                {
                    if let MeshAction::SendChunks { link_id, chunks } = act {
                        if link_id == a_link {
                            to_b.extend(chunks);
                        }
                    }
                }
            }
        }
    }

    #[test]
    fn multi_hop_store_and_forward_a_to_b_to_c() {
        let now = 1_000_000;
        let mut alice = Node::new("Alice", now);
        let mut bob = Node::new("Bob", now); // Relay node: does NOT know Alice or Carol!
        let mut carol = Node::new("Carol", now);

        alice.add(&carol, now);
        carol.add(&alice, now);

        // Alice composes a message to Carol while completely offline.
        let (sent, _pkt) = send_text(
            &alice.id,
            &alice.store,
            "Alice",
            &carol.id.ed25519(),
            "meet at 5",
            now,
        )
        .unwrap();
        assert_eq!(sent.status, Status::Pending);

        // Phase 1: Alice meets Bob (20-byte BLE MTU chunks -> exercises fragmentation!).
        let mut init = alice.mesh.on_link_connected(1, true, 20, now + 1);
        init.extend(bob.mesh.on_link_connected(2, false, 20, now + 1));
        pump_link(&mut alice, 1, &mut bob, 2, init, now + 2);

        // Alice's message is now marked Sent, and Bob holds the encrypted packet in store-and-forward.
        assert_eq!(
            alice.store.message(&sent.id).unwrap().unwrap().status,
            Status::Sent
        );
        // Bob CANNOT read Alice's message (no contact, no messages stored).
        assert!(bob.store.all_messages().unwrap().is_empty());
        assert_eq!(bob.store.packet_index().unwrap().len(), 1);

        // Alice and Bob disconnect.
        alice.mesh.on_link_disconnected(1);
        bob.mesh.on_link_disconnected(2);

        // Phase 2: Later, Bob walks near Carol and connects.
        let mut init2 = bob.mesh.on_link_connected(3, true, 20, now + 100);
        init2.extend(carol.mesh.on_link_connected(4, false, 20, now + 100));
        pump_link(&mut bob, 3, &mut carol, 4, init2, now + 101);

        // Carol received and decrypted Alice's message!
        let carol_msgs = carol.store.messages(&alice.id.ed25519(), 10).unwrap();
        assert_eq!(carol_msgs.len(), 1);
        assert_eq!(carol_msgs[0].text, "meet at 5");
        assert_eq!(carol_msgs[0].id, sent.id);

        // Carol also produced a delivery receipt, which Bob picked up!
        bob.mesh.on_link_disconnected(3);
        carol.mesh.on_link_disconnected(4);

        // Phase 3: Bob walks back near Alice -> receipt arrives -> Alice marks Delivered!
        let mut init3 = alice.mesh.on_link_connected(5, true, 185, now + 200);
        init3.extend(bob.mesh.on_link_connected(6, false, 185, now + 200));
        pump_link(&mut alice, 5, &mut bob, 6, init3, now + 201);

        assert_eq!(
            alice.store.message(&sent.id).unwrap().unwrap().status,
            Status::Delivered
        );
    }

    #[test]
    fn duplicate_packets_and_ttl_limit_are_enforced() {
        let now = 2_000_000;
        let mut alice = Node::new("Alice", now);
        let mut relay = Node::new("Relay", now);
        let carol = Node::new("Carol", now);
        alice.add(&carol, now);

        let (_, mut pkt) = send_text(
            &alice.id,
            &alice.store,
            "Alice",
            &carol.id.ed25519(),
            "hop test",
            now,
        )
        .unwrap();

        // Connect Alice and Relay.
        let mut init = alice.mesh.on_link_connected(1, true, 185, now);
        init.extend(relay.mesh.on_link_connected(2, false, 185, now));
        pump_link(&mut alice, 1, &mut relay, 2, init, now);

        // Relay decremented TTL by 1.
        let stored_raw = relay.store.packet(&pkt.id).unwrap().unwrap();
        let stored_pkt: MeshPacket = protocol::decode(&stored_raw).unwrap();
        assert_eq!(stored_pkt.ttl, pkt.ttl - 1);

        // A packet with ttl == 1 is NOT stored for further relay by an intermediate node.
        pkt.id = [0xAA; 16];
        pkt.ttl = 1;
        let act = alice
            .mesh
            .send_msg(1, &LinkMsg::Packet(pkt.clone()))
            .unwrap();
        pump_link(&mut alice, 1, &mut relay, 2, vec![act], now + 1);
        assert!(relay.store.packet(&pkt.id).unwrap().is_none());
    }

    #[test]
    fn discovery_id_rotates_and_malformed_input_disconnects() {
        let now = 3_000_000;
        let mut node = Node::new("N", now);
        let id1 = node.mesh.discovery_id();
        node.mesh
            .tick(&mut node.id, &node.store, now + DISCOVERY_ROTATION_SECS - 1);
        assert_eq!(node.mesh.discovery_id(), id1);
        node.mesh
            .tick(&mut node.id, &node.store, now + DISCOVERY_ROTATION_SECS);
        assert_ne!(node.mesh.discovery_id(), id1);

        node.mesh.on_link_connected(9, false, 20, now);
        let acts =
            node.mesh
                .on_link_bytes(9, &[0xff, 0xff, 0x01], &mut node.id, &node.store, "N", now);
        assert!(acts.contains(&MeshAction::Disconnect { link_id: 9 }));
        assert_eq!(node.mesh.link_count(), 0);
    }

    #[test]
    fn expired_messages_transition_to_failed() {
        let now = 4_000_000;
        let mut alice = Node::new("Alice", now);
        let bob = Node::new("Bob", now);
        alice.add(&bob, now);

        let (sent, _) = send_text(
            &alice.id,
            &alice.store,
            "Alice",
            &bob.id.ed25519(),
            "old",
            now,
        )
        .unwrap();
        assert_eq!(sent.status, Status::Pending);

        let acts = alice
            .mesh
            .tick(&mut alice.id, &alice.store, sent.expires_at + 1);
        assert!(acts.contains(&MeshAction::ConversationsChanged));
        assert_eq!(
            alice.store.message(&sent.id).unwrap().unwrap().status,
            Status::Failed
        );
    }
}
