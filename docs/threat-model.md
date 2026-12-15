# MISO Threat Model (Dual-Transport)

## Security Goals

1. **End-to-End Confidentiality & Integrity in Both Modes**: Only the intended recipient can read or authenticate messages, voice notes, images, files, edits, deletes, reactions, or receipts — whether delivered over the Internet relay, direct Bluetooth, or multi-hop Bluetooth mesh.
2. **Accountless Identity**: No phone numbers, emails, passwords, or centralized user profiles. All cryptographic keys are generated locally on the device.
3. **Forward Secrecy & Replay Protection**: Olm Double Ratchet provides per-message ratcheting; `seen` packet tracking, `Inner.id == MeshPacket.id` binding, and duplicate `PreKeyMessage` `session_id` rejection prevent replays across and within transports.
4. **Identity Verification**: In-person QR invitations and 60-digit safety numbers (`5200`-iteration SHA-512 over Ed25519 + Curve25519 keys) detect MITM key substitution.
5. **Local Data Protection**: SQLite is encrypted field-by-field with `XChaCha20-Poly1305` under an Android Keystore-wrapped master key; cloud auto-backup is disabled (`allowBackup="false"`).

## Adversaries & Mitigations

### 1. Internet Relay Operator or Network Observer (Mode 1 — Internet)
- **What the relay CANNOT see**:
  - Plaintext message contents, media, voice notes, nicknames, or sender identities (hidden inside HPKE + Olm ciphertext padded to fixed buckets).
  - Private cryptographic keys or local conversation history (never sent to or stored by the relay).
- **What the relay CAN observe (Explicit Metadata Disclosure)**:
  - Connection IP addresses and TLS/WebSocket connection timestamps.
  - The recipient's opaque `routing_id` (`SHA-256("MISO-relay-route-v1" || ed25519)`) and the authenticated client's `ed25519` public key during challenge-response login.
  - Coarse traffic timing, packet counts, and padded envelope size buckets.
- **Mitigations**:
  - TLS (`wss://`) with full certificate & hostname verification protects transport against passive network observers.
  - Envelopes are kept strictly in RAM (never written to disk), deleted immediately upon `AckDelivery`, and purged automatically upon `expires_at`.
  - Per-connection rate limits (`90` envelopes/min), per-mailbox queue cap (`128`), global queue cap (`8,192`), and strict frame bounds (`20 KiB`) prevent flooding.
  - Users can self-host `relay/` (`miso_relay`) and point the app at their own relay URL at any time.

### 2. Passive Bluetooth / RF Observer (Mode 2 — Nearby)
- **Mitigations**: BLE advertisements expose only MISO's service UUID and an 8-byte rotating random discovery ID (rotated every 15 minutes). All GATT frames run inside ephemeral `Noise_NN_25519_ChaChaPoly_SHA256` link encryption.
- **Residual Risk**: Radio observers can still notice BLE controller MAC rotation and coarse RF traffic timing.

### 3. Malicious Intermediate Mesh Relay Device (`A -> B -> C`)
- **Mitigations**: Relay `B` only sees `(id, ttl, expires_at, padded HPKE ciphertext)`. Tampering breaks the HPKE Poly1305 tag (`AAD = "MISO-packet-v1" || id || expires_at`). Flooding is bounded by per-link rate limits (`60` packets/min), `MAX_TTL = 7`, and bounded foreign relay cache (`128` packets / `512 KiB`).
- **Residual Risk**: A malicious relay can drop packets (selective DoS). Delivery relies on honest relays, direct Bluetooth contact, or Internet mode when available.

### 4. Active Impersonator / MITM
- **Mitigations**: Every `SignedBundle` is Ed25519-signed; MISO refuses to change a stored contact's Curve25519 key for an existing Ed25519 key; QR invitations and 60-digit safety numbers verify peer keys out-of-band.

### 5. Offline Physical Access to Device / Backup
- **Mitigations**: Android Keystore-wrapped master key (StrongBox/TEE), `XChaCha20-Poly1305` per-field encryption, optional biometric/screen App Lock, optional `FLAG_SECURE` screenshot protection, and `Argon2id` (`64 MiB`) encrypted `.misobak` backups.

## Known Limitations
- **No Group Messaging Protocol Yet**: MISO implements 1-to-1 Olm + HPKE encryption only.
- **Fallback Prekey Trade-off**: Asynchronous offline session initiation uses a 30-day rotating signed fallback prekey until the peer replies and Double Ratchet ephemeral keys advance.
- **No Account Recovery**: Losing both device and encrypted backup permanently loses access.
- **No Push Notification Servers (No FCM/Firebase)**: Delivery occurs while the app or foreground service is active; Android OEM battery optimization may throttle background connections.
