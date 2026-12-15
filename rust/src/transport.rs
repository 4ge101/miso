//! Unified transport manager coordinating Internet relay and Nearby Bluetooth (direct + mesh).
//!
//! One local cryptographic identity, one `MeshPacket` encrypted envelope format,
//! one encrypted conversation history, and two independent delivery transports:
//! - Mode 1 (`Internet`, default): Accountless WebSocket relay for global reach.
//! - Mode 2 (`Nearby`): Native BLE direct + multi-hop store-and-forward mesh.

use crate::bluetooth::BluetoothTransport;
use crate::identity::{routing_id_for_ed25519, Identity};
use crate::internet::{InternetAction, InternetClient, InternetStatus};
use crate::mesh::{ConnectedPeer, MeshAction};
use crate::protocol::{MeshPacket, PacketId};
use crate::storage::{Store, TRANSPORT_MODE_INTERNET, TRANSPORT_MODE_NEARBY};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TransportMode {
    Internet,
    Nearby,
}

impl TransportMode {
    pub fn from_code(code: u8) -> Self {
        match code {
            TRANSPORT_MODE_NEARBY => Self::Nearby,
            _ => Self::Internet,
        }
    }

    pub fn code(self) -> u8 {
        match self {
            Self::Internet => TRANSPORT_MODE_INTERNET,
            Self::Nearby => TRANSPORT_MODE_NEARBY,
        }
    }
}

/// Actions emitted by `TransportManager` to the Android platform layer.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TransportAction {
    BleSendChunks { link_id: u64, chunks: Vec<Vec<u8>> },
    BleDisconnect { link_id: u64 },
    InternetSendFrame { frame: Vec<u8> },
    InternetClose,
    MessageReceived {
        contact_ed25519: [u8; 32],
        message_id: PacketId,
    },
    MessagesDelivered { ids: Vec<PacketId> },
    PeersChanged,
    ConversationsChanged,
    TransportStateChanged,
}

pub struct TransportManager {
    mode: TransportMode,
    auto_fallback_nearby: bool,
    bluetooth: BluetoothTransport,
    internet: InternetClient,
}

impl TransportManager {
    pub fn new(now: u64, mode: TransportMode, auto_fallback_nearby: bool) -> Self {
        Self {
            mode,
            auto_fallback_nearby,
            bluetooth: BluetoothTransport::new(now),
            internet: InternetClient::new(),
        }
    }

    pub fn mode(&self) -> TransportMode {
        self.mode
    }

    pub fn set_mode(&mut self, mode: TransportMode, store: &Store, now: u64) -> Vec<TransportAction> {
        let mut out = Vec::new();
        if self.mode != mode {
            self.mode = mode;
            out.push(TransportAction::TransportStateChanged);
        }
        // When switching into Internet mode with an active relay connection, flush queued packets.
        if self.mode == TransportMode::Internet && self.internet.is_connected() {
            let acts = self.internet.flush_pending(store, now);
            self.map_internet_actions(acts, store, &mut out);
        }
        out
    }

    pub fn auto_fallback_nearby(&self) -> bool {
        self.auto_fallback_nearby
    }

    pub fn set_auto_fallback_nearby(&mut self, enabled: bool) {
        self.auto_fallback_nearby = enabled;
    }

    // ---- Bluetooth delegation ----

    pub fn discovery_id(&self) -> [u8; 8] {
        self.bluetooth.discovery_id()
    }

    pub fn is_discoverable(&self) -> bool {
        self.bluetooth.is_discoverable()
    }

    pub fn set_discoverable(&mut self, enabled: bool) {
        self.bluetooth.set_discoverable(enabled);
    }

    pub fn connected_peers(&self) -> Vec<ConnectedPeer> {
        self.bluetooth.connected_peers()
    }

    pub fn ble_link_count(&self) -> usize {
        self.bluetooth.link_count()
    }

    pub fn is_contact_nearby_connected(&self, ed25519: &[u8; 32]) -> bool {
        self.bluetooth.is_contact_directly_connected(ed25519)
    }

    pub fn on_ble_link_connected(
        &mut self,
        link_id: u64,
        initiator: bool,
        mtu_payload: usize,
        now: u64,
    ) -> Vec<TransportAction> {
        let acts = self
            .bluetooth
            .on_link_connected(link_id, initiator, mtu_payload, now);
        let mut out = Vec::new();
        self.map_mesh_actions(acts, &mut out);
        out
    }

    pub fn on_ble_link_mtu_changed(&mut self, link_id: u64, mtu_payload: usize) {
        self.bluetooth.on_link_mtu_changed(link_id, mtu_payload);
    }

    pub fn on_ble_link_disconnected(&mut self, link_id: u64) -> Vec<TransportAction> {
        let acts = self.bluetooth.on_link_disconnected(link_id);
        let mut out = Vec::new();
        self.map_mesh_actions(acts, &mut out);
        out
    }

    pub fn on_ble_link_bytes(
        &mut self,
        link_id: u64,
        bytes: &[u8],
        identity: &mut Identity,
        store: &Store,
        local_nickname: &str,
        now: u64,
    ) -> Vec<TransportAction> {
        let acts = self
            .bluetooth
            .on_link_bytes(link_id, bytes, identity, store, local_nickname, now);
        let mut out = Vec::new();
        self.map_mesh_actions(acts, &mut out);
        // Also flush any freshly queued receipts over the internet relay if connected.
        if self.internet.is_connected() {
            let i_acts = self.internet.flush_pending(store, now);
            self.map_internet_actions(i_acts, store, &mut out);
        }
        out
    }

    // ---- Internet relay delegation ----

    pub fn internet_status(&self) -> &InternetStatus {
        self.internet.status()
    }

    pub fn is_internet_connected(&self) -> bool {
        self.internet.is_connected()
    }

    pub fn is_contact_online_internet(&self, ed25519: &[u8; 32]) -> bool {
        self.internet.is_contact_online(ed25519)
    }

    pub fn internet_online_count(&self) -> usize {
        self.internet.online_count()
    }

    pub fn on_internet_connecting(&mut self) -> Vec<TransportAction> {
        let acts = self.internet.on_connecting();
        let mut out = Vec::new();
        for a in acts {
            if a == InternetAction::StatusChanged {
                out.push(TransportAction::TransportStateChanged);
            }
        }
        out
    }

    pub fn on_internet_socket_open(&mut self) -> Vec<TransportAction> {
        let acts = self.internet.on_socket_open();
        let mut out = Vec::new();
        for a in acts {
            if a == InternetAction::StatusChanged {
                out.push(TransportAction::TransportStateChanged);
            }
        }
        out
    }

    pub fn on_internet_disconnected(&mut self, error: Option<String>) -> Vec<TransportAction> {
        let acts = self.internet.on_disconnected(error);
        let mut out = Vec::new();
        for a in acts {
            match a {
                InternetAction::StatusChanged | InternetAction::PresenceChanged => {
                    out.push(TransportAction::TransportStateChanged);
                }
                _ => {}
            }
        }
        out
    }

    pub fn on_internet_binary_frame(
        &mut self,
        bytes: &[u8],
        identity: &mut Identity,
        store: &Store,
        local_nickname: &str,
        now: u64,
    ) -> Vec<TransportAction> {
        let acts = self
            .internet
            .on_binary_frame(bytes, identity, store, local_nickname, now);
        let mut out = Vec::new();
        self.map_internet_actions(acts, store, &mut out);
        out
    }

    pub fn refresh_internet_presence(&mut self, store: &Store, now: u64) -> Vec<TransportAction> {
        let acts = self.internet.query_presence(store, now);
        let mut out = Vec::new();
        self.map_internet_actions(acts, store, &mut out);
        out
    }

    // ---- Unified Outbound Dispatch ----

    /// Dispatches a newly created encrypted `MeshPacket` using the active transport policy:
    /// - `Internet` mode: sends over the internet relay when connected; if disconnected and
    ///   `auto_fallback_nearby` is enabled by the user, delivers over Bluetooth only when an
    ///   active nearby BLE link exists.
    /// - `Nearby` mode: sends over active Bluetooth direct/mesh links immediately.
    ///
    /// In every mode, the packet remains stored in SQLite (`packets` + `packet_routes`) until
    /// an authenticated E2E delivery receipt arrives or it expires, so switching modes or
    /// reconnecting automatically synchronizes undelivered messages without duplication.
    pub fn dispatch_local_packet(&mut self, pkt: &MeshPacket, store: &Store) -> Vec<TransportAction> {
        let mut out = Vec::new();
        let route = store.packet_route(&pkt.id).ok().flatten();

        match self.mode {
            TransportMode::Internet => {
                if self.internet.is_connected() {
                    if let Some(r) = route {
                        let acts = self.internet.send_packet(r.routing_id, pkt.clone());
                        self.map_internet_actions(acts, store, &mut out);
                    }
                } else if self.auto_fallback_nearby {
                    let reachable_nearby = route.as_ref().is_some_and(|r| {
                        self.bluetooth
                            .is_contact_directly_connected(&r.recipient_ed25519)
                    }) || self.bluetooth.has_ready_link();
                    if reachable_nearby {
                        let ble_acts = self.bluetooth.broadcast_local_packet(pkt, store);
                        self.map_mesh_actions(ble_acts, &mut out);
                    }
                }
            }
            TransportMode::Nearby => {
                if self.bluetooth.has_ready_link() {
                    let ble_acts = self.bluetooth.broadcast_local_packet(pkt, store);
                    self.map_mesh_actions(ble_acts, &mut out);
                }
            }
        }
        out
    }

    /// Periodic maintenance across both transports: rotates discovery IDs & prekeys, prunes
    /// expired packets, refreshes BLE inventories, pings internet relay, and flushes queues.
    pub fn tick(&mut self, identity: &mut Identity, store: &Store, now: u64) -> Vec<TransportAction> {
        let mut out = Vec::new();
        let ble_acts = self.bluetooth.tick(identity, store, now);
        self.map_mesh_actions(ble_acts, &mut out);
        let net_acts = self.internet.tick(store, now);
        self.map_internet_actions(net_acts, store, &mut out);
        out
    }

    pub fn contact_routing_id_hex(ed25519: &[u8; 32]) -> String {
        routing_id_for_ed25519(ed25519)
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect()
    }

    fn map_mesh_actions(&self, acts: Vec<MeshAction>, out: &mut Vec<TransportAction>) {
        for act in acts {
            match act {
                MeshAction::SendChunks { link_id, chunks } => {
                    out.push(TransportAction::BleSendChunks { link_id, chunks });
                }
                MeshAction::Disconnect { link_id } => {
                    out.push(TransportAction::BleDisconnect { link_id });
                }
                MeshAction::MessageReceived {
                    contact_ed25519,
                    message_id,
                } => {
                    out.push(TransportAction::MessageReceived {
                        contact_ed25519,
                        message_id,
                    });
                }
                MeshAction::MessagesDelivered { ids } => {
                    out.push(TransportAction::MessagesDelivered { ids });
                }
                MeshAction::PeersChanged => out.push(TransportAction::PeersChanged),
                MeshAction::ConversationsChanged => {
                    out.push(TransportAction::ConversationsChanged);
                }
            }
        }
    }

    fn map_internet_actions(
        &mut self,
        acts: Vec<InternetAction>,
        store: &Store,
        out: &mut Vec<TransportAction>,
    ) {
        for act in acts {
            match act {
                InternetAction::SendFrame(frame) => {
                    out.push(TransportAction::InternetSendFrame { frame });
                }
                InternetAction::CloseSocket => out.push(TransportAction::InternetClose),
                InternetAction::StatusChanged | InternetAction::PresenceChanged => {
                    out.push(TransportAction::TransportStateChanged);
                }
                InternetAction::MessageReceived {
                    contact_ed25519,
                    message_id,
                } => {
                    out.push(TransportAction::MessageReceived {
                        contact_ed25519,
                        message_id,
                    });
                }
                InternetAction::MessagesDelivered { ids } => {
                    out.push(TransportAction::MessagesDelivered { ids });
                }
                InternetAction::ConversationsChanged => {
                    out.push(TransportAction::ConversationsChanged);
                }
                InternetAction::OutboundReceipt(rp) => {
                    // If a nearby BLE link is also active, forward the receipt there too.
                    if self.bluetooth.has_ready_link() {
                        let ble_acts = self.bluetooth.broadcast_local_packet(&rp, store);
                        self.map_mesh_actions(ble_acts, out);
                    }
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::crypto;
    use crate::messages::{send_text, upsert_contact};
    use crate::protocol::{self, RelayClientMsg, RelayServerMsg};
    use crate::storage::tests::temp_db;
    use crate::storage::Status;

    struct DualNode {
        name: String,
        id: Identity,
        store: Store,
        tm: TransportManager,
    }

    impl DualNode {
        fn new(name: &str, mode: TransportMode, now: u64) -> Self {
            Self {
                name: name.into(),
                id: Identity::generate(now),
                store: Store::open(temp_db(), &crypto::random_bytes::<32>()).unwrap(),
                tm: TransportManager::new(now, mode, false),
            }
        }

        fn add(&self, other: &DualNode, now: u64) {
            upsert_contact(
                &self.store,
                &self.id.ed25519(),
                other.id.bundle(),
                &other.name,
                true,
                now,
            )
            .unwrap();
        }
    }

    fn pump_ble(
        a: &mut DualNode,
        a_link: u64,
        b: &mut DualNode,
        b_link: u64,
        initial: Vec<TransportAction>,
        now: u64,
    ) {
        let mut to_b: Vec<Vec<u8>> = Vec::new();
        let mut to_a: Vec<Vec<u8>> = Vec::new();
        for act in initial {
            if let TransportAction::BleSendChunks { link_id, chunks } = act {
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
                    .tm
                    .on_ble_link_bytes(b_link, &chunk, &mut b.id, &b.store, &b.name, now)
                {
                    if let TransportAction::BleSendChunks { link_id, chunks } = act {
                        if link_id == b_link {
                            to_a.extend(chunks);
                        }
                    }
                }
            }
            for chunk in std::mem::take(&mut to_a) {
                for act in a
                    .tm
                    .on_ble_link_bytes(a_link, &chunk, &mut a.id, &a.store, &a.name, now)
                {
                    if let TransportAction::BleSendChunks { link_id, chunks } = act {
                        if link_id == a_link {
                            to_b.extend(chunks);
                        }
                    }
                }
            }
        }
    }

    #[test]
    fn scenarios_e_and_f_cross_transport_sync_without_duplicates() {
        let now = 8_000_000;
        let mut alice = DualNode::new("Alice", TransportMode::Nearby, now);
        let mut bob = DualNode::new("Bob", TransportMode::Nearby, now);
        alice.add(&bob, now);
        bob.add(&alice, now);

        let alice_fp_before = alice.id.fingerprint();

        // Scenario E: Alice sends message 1 over Bluetooth while offline.
        let (m1, p1) = send_text(&alice.id, &alice.store, "Alice", &bob.id.ed25519(), "sent via BLE", now).unwrap();
        let mut init = alice.tm.on_ble_link_connected(1, true, 185, now);
        init.extend(bob.tm.on_ble_link_connected(2, false, 185, now));
        init.extend(alice.tm.dispatch_local_packet(&p1, &alice.store));
        pump_ble(&mut alice, 1, &mut bob, 2, init, now + 1);

        assert_eq!(bob.store.messages(&alice.id.ed25519(), 10).unwrap().len(), 1);
        assert_eq!(alice.store.message(&m1.id).unwrap().unwrap().status, Status::Delivered);

        // Bluetooth disconnects. Alice queues message 2 while completely disconnected.
        alice.tm.on_ble_link_disconnected(1);
        bob.tm.on_ble_link_disconnected(2);
        let (m2, p2) = send_text(
            &alice.id,
            &alice.store,
            "Alice",
            &bob.id.ed25519(),
            "queued offline then synced via internet",
            now + 10,
        )
        .unwrap();
        let empty_acts = alice.tm.dispatch_local_packet(&p2, &alice.store);
        assert!(empty_acts.is_empty());
        assert_eq!(alice.store.message(&m2.id).unwrap().unwrap().status, Status::Pending);

        // Scenario F: Alice switches to Internet mode and reconnects -> queued m2 flushes automatically!
        alice.tm.set_mode(TransportMode::Internet, &alice.store, now + 20);
        assert_eq!(alice.id.fingerprint(), alice_fp_before);
        alice.tm.on_internet_socket_open();
        let auth_ok_acts = alice.tm.on_internet_binary_frame(
            &protocol::encode(&RelayServerMsg::AuthOk {
                routing_id: alice.id.routing_id(),
                queued_count: 0,
            }),
            &mut alice.id,
            &alice.store,
            "Alice",
            now + 21,
        );

        let flushed_p2 = auth_ok_acts
            .iter()
            .find_map(|a| match a {
                TransportAction::InternetSendFrame { frame } => {
                    match protocol::decode::<RelayClientMsg>(frame).ok()? {
                        RelayClientMsg::Send { packet, .. } if packet.id == m2.id => Some(packet),
                        _ => None,
                    }
                }
                _ => None,
            })
            .expect("queued offline BLE message flushed over internet on reconnect");

        // Bob switches to Internet mode, receives m2, AND even if m1 were replayed it is NOT duplicated!
        bob.tm.set_mode(TransportMode::Internet, &bob.store, now + 22);
        bob.tm.on_internet_socket_open();
        bob.tm.on_internet_binary_frame(
            &protocol::encode(&RelayServerMsg::AuthOk {
                routing_id: bob.id.routing_id(),
                queued_count: 2,
            }),
            &mut bob.id,
            &bob.store,
            "Bob",
            now + 22,
        );
        // Re-deliver m1 (already received over BLE) + deliver m2 -> Bob must have exactly 2 messages!
        bob.tm.on_internet_binary_frame(
            &protocol::encode(&RelayServerMsg::Deliver { packet: p1 }),
            &mut bob.id,
            &bob.store,
            "Bob",
            now + 23,
        );
        let deliver_m2 = bob.tm.on_internet_binary_frame(
            &protocol::encode(&RelayServerMsg::Deliver { packet: flushed_p2 }),
            &mut bob.id,
            &bob.store,
            "Bob",
            now + 24,
        );

        let bob_history = bob.store.messages(&alice.id.ed25519(), 10).unwrap();
        assert_eq!(bob_history.len(), 2);
        assert_eq!(bob_history[0].text, "sent via BLE");
        assert_eq!(bob_history[1].text, "queued offline then synced via internet");

        // Bob's encrypted receipt travels back over internet -> Alice marks m2 Delivered!
        let receipt_pkt = deliver_m2
            .iter()
            .find_map(|a| match a {
                TransportAction::InternetSendFrame { frame } => {
                    match protocol::decode::<RelayClientMsg>(frame).ok()? {
                        RelayClientMsg::Send { packet, .. } => Some(packet),
                        _ => None,
                    }
                }
                _ => None,
            })
            .expect("receipt sent over internet");
        alice.tm.on_internet_binary_frame(
            &protocol::encode(&RelayServerMsg::Deliver {
                packet: receipt_pkt,
            }),
            &mut alice.id,
            &alice.store,
            "Alice",
            now + 25,
        );
        assert_eq!(alice.store.message(&m2.id).unwrap().unwrap().status, Status::Delivered);
    }
}
