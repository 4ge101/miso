//! Bluetooth Low Energy (direct + multi-hop mesh) transport facade over `MeshRouter`.
//!
//! Keeps BLE link state, peer reachability checks, and mesh forwarding logic behind
//! a clean transport boundary used by `TransportManager`.

use crate::identity::Identity;
use crate::mesh::{ConnectedPeer, MeshAction, MeshRouter};
use crate::protocol::MeshPacket;
use crate::storage::Store;

pub struct BluetoothTransport {
    router: MeshRouter,
}

impl BluetoothTransport {
    pub fn new(now: u64) -> Self {
        Self {
            router: MeshRouter::new(now),
        }
    }

    pub fn discovery_id(&self) -> [u8; 8] {
        self.router.discovery_id()
    }

    pub fn is_discoverable(&self) -> bool {
        self.router.is_discoverable()
    }

    pub fn set_discoverable(&mut self, enabled: bool) {
        self.router.set_discoverable(enabled);
    }

    pub fn connected_peers(&self) -> Vec<ConnectedPeer> {
        self.router.connected_peers()
    }

    pub fn link_count(&self) -> usize {
        self.router.link_count()
    }

    /// Returns true if the specified contact currently has a direct, Noise-authenticated
    /// Bluetooth link with completed handshake.
    pub fn is_contact_directly_connected(&self, ed25519: &[u8; 32]) -> bool {
        self.router.connected_peers().iter().any(|p| {
            p.handshake_complete
                && p.bundle
                    .as_ref()
                    .is_some_and(|b| b.ed25519 == *ed25519)
        })
    }

    /// Returns true if at least one Noise-ready BLE link is active (direct contact or mesh relay).
    pub fn has_ready_link(&self) -> bool {
        self.router
            .connected_peers()
            .iter()
            .any(|p| p.handshake_complete)
    }

    pub fn on_link_connected(
        &mut self,
        link_id: u64,
        initiator: bool,
        mtu_payload: usize,
        now: u64,
    ) -> Vec<MeshAction> {
        self.router
            .on_link_connected(link_id, initiator, mtu_payload, now)
    }

    pub fn on_link_mtu_changed(&mut self, link_id: u64, mtu_payload: usize) {
        self.router.on_link_mtu_changed(link_id, mtu_payload);
    }

    pub fn on_link_disconnected(&mut self, link_id: u64) -> Vec<MeshAction> {
        self.router.on_link_disconnected(link_id)
    }

    pub fn on_link_bytes(
        &mut self,
        link_id: u64,
        bytes: &[u8],
        identity: &mut Identity,
        store: &Store,
        local_nickname: &str,
        now: u64,
    ) -> Vec<MeshAction> {
        self.router
            .on_link_bytes(link_id, bytes, identity, store, local_nickname, now)
    }

    pub fn broadcast_local_packet(&mut self, pkt: &MeshPacket, store: &Store) -> Vec<MeshAction> {
        self.router.broadcast_local_packet(pkt, store)
    }

    pub fn tick(&mut self, identity: &mut Identity, store: &Store, now: u64) -> Vec<MeshAction> {
        self.router.tick(identity, store, now)
    }
}
