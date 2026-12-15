# MISO — Dual-Mode Private Messenger (Internet + Offline Bluetooth Mesh)

MISO is a native Android messaging application powered by a shared Rust cryptographic and dual-transport core. It requires **no accounts, no phone numbers, no email addresses, no passwords, no Firebase/FCM, and no analytics**.

MISO supports **two independent communication modes** inside one application sharing the same local cryptographic identity, contacts, end-to-end encryption, and conversation history:

1. **Mode 1 — Internet Messaging (Default)**: Communicate globally over TLS-protected WebSockets (`wss://`) through a minimal, privacy-conscious, accountless Rust relay (`relay/`).
2. **Mode 2 — Nearby Bluetooth Messaging**: Communicate completely offline with nearby MISO phones over native Android Bluetooth Low Energy (BLE) — both directly and across multi-hop store-and-forward relays (`A -> B -> C`).

See [docs/architecture.md](docs/architecture.md) and [docs/threat-model.md](docs/threat-model.md) for protocol, cryptography, and metadata details.

## Project Structure

```text
miso/
├── rust/                  # Shared Rust core (UniFFI -> libmiso_core.so)
│   └── src/
│       ├── identity.rs    # Ed25519 + Curve25519 + X25519 mailbox + RoutingId
│       ├── crypto.rs      # RFC 9180 HPKE, XChaCha20-Poly1305, Argon2id
│       ├── protocol.rs    # Unified MeshPacket, Relay wire protocol, Noise_NN
│       ├── messages.rs    # Olm Double Ratchet + HPKE sealed envelopes
│       ├── internet.rs    # Accountless Ed25519 challenge-auth relay client
│       ├── bluetooth.rs   # BLE direct & mesh reachability transport facade
│       ├── mesh.rs        # Store-and-forward router, TTL, dedup, rate limits
│       ├── transport.rs   # Unified TransportManager (Internet + Nearby sync)
│       ├── storage.rs     # Encrypted SQLite v3 + encrypted packet routes
│       └── backup.rs      # Argon2id-protected encrypted backups
├── relay/                 # Minimal accountless Rust WebSocket relay server
│   └── src/
│       ├── main.rs        # TCP/WebSocket server, auth, rate limits, tests
│       ├── ws.rs          # RFC 6455 WebSocket handshake & framing
│       └── state.rs       # Bounded temporary in-memory encrypted queues
├── android/               # Native Kotlin + Jetpack Compose Android app
│   └── app/src/main/java/miso/
│       ├── platform/      # InternetRelayClient (wss://) + NetworkMonitor
│       ├── bluetooth/     # BleTransport + BleProtocol + MeshForegroundService
│       ├── permissions/   # Minimal on-demand runtime permissions
│       └── ui/            # Dual-mode selector, Chats, Nearby, Chat, Settings
└── docs/
    ├── architecture.md
    └── threat-model.md
```

## Build & Run Instructions

### 1. Run Rust Core & Relay Tests
```bash
cargo test --manifest-path rust/Cargo.toml
cargo clippy --manifest-path rust/Cargo.toml --all-targets -- -D warnings

cargo test --manifest-path relay/Cargo.toml
cargo clippy --manifest-path relay/Cargo.toml --all-targets -- -D warnings
```

### 2. Run the Minimal Rust Internet Relay (`relay/`)
For local Wi-Fi/LAN testing between phones:
```bash
MISO_RELAY_BIND=0.0.0.0:8443 cargo run --release --manifest-path relay/Cargo.toml
```
Then on both Android phones in MISO, open **Settings -> Internet relay server** (or tap **Set relay** on the Chats screen) and enter:
- **Local LAN testing**: `ws://<your-computer-lan-ip>:8443/ws`
- **Production / global**: `wss://<your-domain>/ws` behind a TLS reverse proxy (Caddy/Nginx forwarding to `127.0.0.1:8443`).

### 3. Cross-Compile Rust Core for Android & Regenerate UniFFI Bindings
```bash
./rust/build-android.sh release
```

### 4. Build the Android APK
```bash
cd android
gradle assembleDebug assembleRelease lintDebug
```

## Testing Both Modes

### Mode 1: Internet Messaging Test
1. Start `miso_relay` (on your LAN or behind a TLS `wss://` domain).
2. Install MISO on two Android phones, create local identities, and configure the same relay URL on both phones.
3. Exchange contacts using **My QR / Scan QR** (or copy/paste the `miso:1:...` invite link).
4. Verify **Relay connected** appears in **INTERNET** mode and send messages, voice notes, images, and files across different networks.
5. Turn off internet on Phone B, send a message from Phone A (held temporarily encrypted on the relay), then reconnect Phone B and confirm delivery + authenticated `Delivered` receipt.

### Mode 2: Offline Nearby Bluetooth & Mesh Test
1. Turn **Airplane Mode ON** and **Bluetooth ON** (no Wi-Fi, no cellular data) on 2–3 physical Android phones.
2. Switch the mode selector on the Chats screen to **NEARBY** and tap **Start discovery** on all phones.
3. For direct chat (2 phones): connect in the **Nearby** tab, verify 60-digit safety numbers, and exchange encrypted messages offline.
4. For multi-hop relay (3 phones `A -> B -> C`): exchange QR invites between `A` and `C`, keep `A` and `C` out of direct Bluetooth range, send a message from `A` to `C`, walk relay phone `B` near `A` then near `C`, and confirm `C` decrypts the message while `B` sees zero plaintext.
5. Re-enable internet on `A` and `C` and switch back to **INTERNET** mode: confirm the same identity, zero duplicate messages, and seamless queue sync.
