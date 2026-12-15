# MISO Dual-Transport Architecture

MISO is a native Android messenger supporting **two independent communication modes** inside a single application, sharing one local cryptographic identity, one end-to-end encryption protocol, one contact list, and one encrypted local message database:

1. **Mode 1 — Internet Messaging (Default)**: Accountless global messaging routed through a minimal, privacy-conscious Rust WebSocket relay (`relay/`).
2. **Mode 2 — Nearby Bluetooth Messaging**: Offline direct device-to-device and multi-hop store-and-forward mesh messaging using native Android BLE APIs.

All cryptographic, protocol, storage, internet state machine, Bluetooth mesh routing, unified transport orchestration, and backup logic lives in Rust (`rust/`) and is exposed to Kotlin (`android/`) via **UniFFI**.

## High-level component split

```text
+----------------------------------------------------------------------+
|  Android App (Kotlin + Jetpack Compose)                              |
|  - UI: Mode Selector (INTERNET / NEARBY), Chats, Nearby, Chat,       |
|        Privacy & Security Center, Appearance Studio, Settings        |
|  - platform/InternetRelayClient.kt (RFC 6455 TLS WebSocket wss://)   |
|  - platform/NetworkMonitor.kt (ConnectivityManager live status)      |
|  - bluetooth/BleTransport.kt (BLE GATT Server + Client + Scanner)    |
|  - bluetooth/MeshForegroundService.kt (user-visible BLE service)     |
|  - permissions/PermissionHelper.kt (minimal BLE/Camera/Mic perms)    |
|  - KeyStoreVault.kt (Android Keystore AES-256-GCM DB key wrapping)   |
+----------------------------------+-----------------------------------+
                                   | UniFFI (miso.core.MisoEngine)
+----------------------------------v-----------------------------------+
|  Rust Core (rust/ -> libmiso_core.so)                                |
|  - identity.rs  : Ed25519 + Curve25519 + X25519 mailbox + RoutingId  |
|  - crypto.rs    : HPKE (RFC 9180), XChaCha20-Poly1305, Argon2id      |
|  - protocol.rs  : Unified MeshPacket + RelayClient/ServerMsg + Noise |
|  - messages.rs  : vodozemac Olm (3DH + Double Ratchet) + HPKE seal   |
|  - internet.rs  : Accountless Ed25519 challenge auth & relay sync    |
|  - bluetooth.rs : BLE link & direct/mesh reachability facade         |
|  - mesh.rs      : Store-and-forward cache, TTL, dedup, rate limits   |
|  - transport.rs : Unified TransportManager (Internet + Nearby)       |
|  - storage.rs   : SQLite v3 (XChaCha20-Poly1305 + encrypted routes)  |
|  - backup.rs    : Argon2id + XChaCha20-Poly1305 backups (v1/v2/v3)   |
+----------------------------------+-----------------------------------+
                                   | Binary WebSocket (wss:// / ws://)
+----------------------------------v-----------------------------------+
|  Minimal Rust Internet Relay (relay/ -> miso_relay)                  |
|  - Zero accounts, zero profiles, zero plaintext, zero disk history   |
|  - Ed25519 challenge-response mailbox ownership proof                |
|  - Bounded temporary in-memory encrypted envelope queue              |
|  - Immediate envelope deletion on AckDelivery or packet expiry       |
|  - Ephemeral online presence + per-connection flood protection       |
+----------------------------------------------------------------------+
```

## One Identity, One Envelope, Two Transports

Every outgoing message (text, reply, edit, delete, reaction, media chunk, or delivery receipt) is encrypted **once** into a single `MeshPacket`:
- Inner plaintext (`Inner`) is encrypted with **vodozemac Olm** (3DH + Double Ratchet).
- The Olm payload + sender's signed key bundle (`SignedBundle`) is sealed into an **RFC 9180 HPKE** envelope (`DHKEM(X25519, HKDF-SHA256)`, `HKDF-SHA256`, `ChaCha20-Poly1305`) padded to fixed size buckets and bound to `("MISO-packet-v1" || id || expires_at)`.
- `TransportManager` dispatches this exact same `MeshPacket` across whichever transport is active:
  - **Internet Mode**: `Sender -> MeshPacket -> TLS WebSocket Relay -> Recipient` (with temporary encrypted relay queue if recipient is offline).
  - **Nearby Mode (Direct)**: `Sender -> MeshPacket -> Noise_NN BLE Link -> Recipient`.
  - **Nearby Mode (Mesh)**: `Sender -> MeshPacket -> Relay Device(s) -> Recipient` (up to `MAX_TTL = 7` hops).
- Switching modes never changes your identity, contacts, or chat history.
- Cross-transport deduplication via the persistent `seen` table and `messages(mid)` primary key ensures a packet arriving over both Bluetooth and Internet never creates duplicate messages.
- Automatic Nearby fallback is **opt-in** and never silently enables Bluetooth discovery without explicit user consent.

## Internet Relay Protocol (`relay/`)

1. Client connects over TLS WebSocket (`wss://`, terminated by Caddy/Nginx/reverse proxy in production, or `ws://` on local LAN for testing).
2. Relay immediately sends `RelayServerMsg::Challenge { nonce: [u8; 32], server_time }`.
3. Client computes `routing_id = SHA-256("MISO-relay-route-v1" || ed25519)` and signs `("MISO-relay-auth-v1" || nonce || routing_id)` using its local Ed25519 identity key, replying with `RelayClientMsg::Auth { ed25519, signature }`.
4. Relay verifies the Ed25519 signature (zero accounts or passwords), replies with `AuthOk { routing_id, queued_count }`, and streams any temporary queued encrypted `MeshPacket` envelopes.
5. Client decrypts via the exact same `messages::try_receive` pipeline, sends `AckDelivery { packet_id }` (causing the relay to immediately erase the ciphertext from memory), and emits an authenticated end-to-end encrypted `Body::Receipt` packet.

## Local Storage & Backups

- SQLite schema v3 encrypts every sensitive record (identity, Olm sessions, contacts, messages, attachments, encrypted packet routing metadata, preferences) with `XChaCha20-Poly1305` + table/row AAD under an Android Keystore-wrapped 256-bit master key.
- Encrypted `.misobak` backups (`MISOBKP1`, payload v3 with v1/v2 backward-compatible restore) use `Argon2id` (`64 MiB`, `t=3`, `p=1`) + `XChaCha20-Poly1305` and export/import via Android's Storage Access Framework.
