//! MISO Minimal Privacy-Conscious Internet Relay (`miso_relay`).
//!
//! - Zero accounts, zero registration, zero passwords, zero plaintext history.
//! - Authenticates mailbox ownership with ephemeral Ed25519 challenge-response signatures.
//! - Routes opaque HPKE+Olm `MeshPacket` envelopes and holds them temporarily in memory
//!   when recipients are offline until delivery acknowledgment or expiration.
//!
//! Usage:
//!   MISO_RELAY_BIND=0.0.0.0:8443 cargo run --release
//!
//! Production deployment: run behind a TLS terminator (Caddy, Nginx, etc.) so mobile
//! clients connect via `wss://`. See `docs/architecture.md` and `docs/threat-model.md`.

mod state;
mod ws;

use std::io::Write;
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::mpsc;
use std::sync::Arc;
use std::thread;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use miso_core::identity::{routing_id_for_ed25519, verify_relay_auth, RoutingId};
use miso_core::protocol::{self, RelayClientMsg, RelayServerMsg, MAX_RELAY_FRAME};

use crate::state::{
    RelayState, CLIENT_CHANNEL_BOUND, MAX_ENVELOPES_PER_WINDOW, RATE_WINDOW_SECS,
};
use crate::ws::{HandshakeOutcome, WsFrame, OP_BINARY, OP_CLOSE, OP_PONG};

const MAX_CONNECTIONS: usize = 1024;
const AUTH_TIMEOUT_SECS: u64 = 15;
const IDLE_READ_TIMEOUT_SECS: u64 = 120;
const SWEEP_INTERVAL_SECS: u64 = 30;

fn now_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn random_nonce() -> [u8; 32] {
    let mut nonce = [0u8; 32];
    getrandom::fill(&mut nonce).expect("OS CSPRNG");
    nonce
}

fn handle_client(mut stream: TcpStream, state: RelayState, active_conns: Arc<AtomicUsize>) {
    let _guard = ConnGuard(active_conns);
    let _ = stream.set_nodelay(true);
    let _ = stream.set_read_timeout(Some(Duration::from_secs(AUTH_TIMEOUT_SECS)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(15)));

    match ws::server_handshake(&mut stream) {
        Ok(HandshakeOutcome::HealthCheck) => return,
        Ok(HandshakeOutcome::WebSocket) => {}
        Err(_) => return,
    }

    // Step 1: Issue fresh random 32-byte challenge for accountless Ed25519 auth.
    let nonce = random_nonce();
    let challenge = protocol::encode(&RelayServerMsg::Challenge {
        nonce,
        server_time: now_secs(),
    });
    if ws::write_server_frame(&mut stream, OP_BINARY, &challenge).is_err() {
        return;
    }

    // Step 2: Read client's Auth response.
    let authed_routing_id: RoutingId = match ws::read_client_frame(&mut stream, MAX_RELAY_FRAME) {
        Ok(WsFrame::Binary(bytes)) => match protocol::decode::<RelayClientMsg>(&bytes) {
            Ok(RelayClientMsg::Auth { ed25519, signature })
                if verify_relay_auth(&ed25519, &nonce, &signature) =>
            {
                routing_id_for_ed25519(&ed25519)
            }
            _ => {
                let err = protocol::encode(&RelayServerMsg::AuthError {
                    reason: "Invalid Ed25519 challenge signature".into(),
                });
                let _ = ws::write_server_frame(&mut stream, OP_BINARY, &err);
                let _ = ws::write_server_frame(&mut stream, OP_CLOSE, &[]);
                return;
            }
        },
        _ => return,
    };

    let _ = stream.set_read_timeout(Some(Duration::from_secs(IDLE_READ_TIMEOUT_SECS)));
    let Ok(mut writer_stream) = stream.try_clone() else {
        return;
    };

    // Dedicated writer thread so incoming relay deliveries never deadlock with socket reads.
    let (tx, rx) = mpsc::sync_channel::<Vec<u8>>(CLIENT_CHANNEL_BOUND);
    let writer_handle = thread::spawn(move || {
        while let Ok(payload) = rx.recv() {
            if payload.is_empty() {
                let _ = ws::write_server_frame(&mut writer_stream, OP_CLOSE, &[]);
                let _ = writer_stream.flush();
                break;
            }
            // Control marker: single byte 0xFF prefixes a PONG frame; normal binary frames start with 0x00.
            let res = if payload[0] == 0xFF {
                ws::write_server_frame(&mut writer_stream, OP_PONG, &payload[1..])
            } else {
                ws::write_server_frame(&mut writer_stream, OP_BINARY, &payload[1..])
            };
            if res.is_err() {
                break;
            }
        }
    });

    let send_binary = |sender: &mpsc::SyncSender<Vec<u8>>, bytes: Vec<u8>| {
        let mut tagged = Vec::with_capacity(bytes.len() + 1);
        tagged.push(0x00);
        tagged.extend_from_slice(&bytes);
        sender.try_send(tagged).is_ok()
    };

    // Bridge raw queued deliveries from RelayState (which sends untagged encoded RelayServerMsg)
    // through a thin forwarding channel or tag directly. Here we give RelayState a tagged sender:
    let (relay_tx, relay_rx) = mpsc::sync_channel::<Vec<u8>>(CLIENT_CHANNEL_BOUND);
    let forward_tx = tx.clone();
    let forwarder = thread::spawn(move || {
        while let Ok(frame) = relay_rx.recv() {
            let mut tagged = Vec::with_capacity(frame.len() + 1);
            tagged.push(0x00);
            tagged.extend_from_slice(&frame);
            if forward_tx.send(tagged).is_err() {
                break;
            }
        }
    });

    let now = now_secs();
    let (conn_id, queued) = state.register_session(authed_routing_id, relay_tx, now);

    // Send AuthOk followed immediately by any queued encrypted envelopes waiting offline.
    let auth_ok = protocol::encode(&RelayServerMsg::AuthOk {
        routing_id: authed_routing_id,
        queued_count: queued.len() as u32,
    });
    if !send_binary(&tx, auth_ok) {
        state.unregister_session(&authed_routing_id, conn_id);
        drop(tx);
        let _ = forwarder.join();
        let _ = writer_handle.join();
        return;
    }
    for pkt in queued {
        let deliver = protocol::encode(&RelayServerMsg::Deliver { packet: pkt });
        if !send_binary(&tx, deliver) {
            break;
        }
    }

    // Step 3: Authenticated read loop with per-connection flood protection.
    let mut rate_window_start = now;
    let mut rate_count: u32 = 0;

    loop {
        match ws::read_client_frame(&mut stream, MAX_RELAY_FRAME) {
            Ok(WsFrame::Binary(bytes)) => {
                let Ok(msg) = protocol::decode::<RelayClientMsg>(&bytes) else {
                    let err = protocol::encode(&RelayServerMsg::Error {
                        code: 400,
                        reason: "Malformed relay message".into(),
                    });
                    let _ = send_binary(&tx, err);
                    break;
                };
                let t = now_secs();
                match msg {
                    RelayClientMsg::Send {
                        recipient_routing_id,
                        packet,
                    } => {
                        if t.saturating_sub(rate_window_start) >= RATE_WINDOW_SECS {
                            rate_window_start = t;
                            rate_count = 0;
                        }
                        rate_count = rate_count.saturating_add(1);
                        if rate_count > MAX_ENVELOPES_PER_WINDOW {
                            let ack = protocol::encode(&RelayServerMsg::SendAck {
                                packet_id: packet.id,
                                accepted: false,
                                recipient_online: false,
                            });
                            let _ = send_binary(&tx, ack);
                            continue;
                        }
                        let (accepted, recipient_online) =
                            state.enqueue_and_route(recipient_routing_id, packet.clone(), t);
                        let ack = protocol::encode(&RelayServerMsg::SendAck {
                            packet_id: packet.id,
                            accepted,
                            recipient_online,
                        });
                        if !send_binary(&tx, ack) {
                            break;
                        }
                    }
                    RelayClientMsg::AckDelivery { packet_id } => {
                        state.ack_delivery(&authed_routing_id, &packet_id);
                    }
                    RelayClientMsg::QueryPresence { routing_ids } => {
                        let online_routing_ids = state.query_presence(&routing_ids);
                        let resp = protocol::encode(&RelayServerMsg::Presence { online_routing_ids });
                        if !send_binary(&tx, resp) {
                            break;
                        }
                    }
                    RelayClientMsg::Ping { ts } => {
                        let pong = protocol::encode(&RelayServerMsg::Pong { ts });
                        if !send_binary(&tx, pong) {
                            break;
                        }
                    }
                    RelayClientMsg::Auth { .. } => {
                        // Already authenticated; ignore duplicate auth.
                    }
                }
            }
            Ok(WsFrame::Ping(data)) => {
                let mut tagged = Vec::with_capacity(data.len() + 1);
                tagged.push(0xFF);
                tagged.extend_from_slice(&data);
                if tx.try_send(tagged).is_err() {
                    break;
                }
            }
            Ok(WsFrame::Pong(_)) => {}
            Ok(WsFrame::Close) | Err(_) => break,
        }
    }

    state.unregister_session(&authed_routing_id, conn_id);
    let _ = tx.try_send(Vec::new());
    drop(tx);
    let _ = forwarder.join();
    let _ = writer_handle.join();
}

struct ConnGuard(Arc<AtomicUsize>);
impl Drop for ConnGuard {
    fn drop(&mut self) {
        self.0.fetch_sub(1, Ordering::AcqRel);
    }
}

pub fn serve(listener: TcpListener, state: RelayState) {
    let active_conns = Arc::new(AtomicUsize::new(0));

    // Background expiry sweeper so expired envelopes never linger in RAM.
    let sweep_state = state.clone();
    thread::spawn(move || loop {
        thread::sleep(Duration::from_secs(SWEEP_INTERVAL_SECS));
        sweep_state.sweep_expired(now_secs());
    });

    for incoming in listener.incoming() {
        let Ok(stream) = incoming else {
            continue;
        };
        let prev = active_conns.fetch_add(1, Ordering::AcqRel);
        if prev >= MAX_CONNECTIONS {
            active_conns.fetch_sub(1, Ordering::AcqRel);
            drop(stream);
            continue;
        }
        let st = state.clone();
        let conns = Arc::clone(&active_conns);
        thread::spawn(move || handle_client(stream, st, conns));
    }
}

fn main() {
    let bind_addr =
        std::env::var("MISO_RELAY_BIND").unwrap_or_else(|_| "0.0.0.0:8443".to_string());
    let listener = TcpListener::bind(&bind_addr).expect("bind MISO relay TCP listener");
    eprintln!("miso_relay listening on {bind_addr} (accountless encrypted WebSocket relay)");
    serve(listener, RelayState::new());
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{BufRead, BufReader, Read};
    use std::net::SocketAddr;

    use miso_core::crypto;
    use miso_core::identity::Identity;
    use miso_core::internet::{InternetAction, InternetClient};
    use miso_core::messages::{send_text, upsert_contact};
    use miso_core::storage::{Status, Store};

    fn temp_db(tag: &str) -> std::path::PathBuf {
        let r: [u8; 8] = crypto::random_bytes();
        let hex: String = r.iter().map(|b| format!("{b:02x}")).collect();
        std::env::temp_dir().join(format!("miso-relay-{tag}-{hex}.db"))
    }

    struct TestWsClient {
        reader: BufReader<TcpStream>,
        writer: TcpStream,
    }

    impl TestWsClient {
        fn connect(addr: SocketAddr) -> Self {
            let mut stream = TcpStream::connect(addr).unwrap();
            stream
                .set_read_timeout(Some(Duration::from_secs(5)))
                .unwrap();
            let req = format!(
                "GET /ws HTTP/1.1\r\n\
                 Host: {addr}\r\n\
                 Upgrade: websocket\r\n\
                 Connection: Upgrade\r\n\
                 Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\
                 Sec-WebSocket-Version: 13\r\n\r\n"
            );
            stream.write_all(req.as_bytes()).unwrap();
            stream.flush().unwrap();

            let mut reader = BufReader::new(stream.try_clone().unwrap());
            let mut status = String::new();
            reader.read_line(&mut status).unwrap();
            assert!(status.contains("101"), "unexpected status: {status}");
            loop {
                let mut line = String::new();
                reader.read_line(&mut line).unwrap();
                if line == "\r\n" || line.is_empty() {
                    break;
                }
            }
            Self {
                reader,
                writer: stream,
            }
        }

        fn send_binary(&mut self, payload: &[u8]) {
            let mask = [0x37, 0xFA, 0x21, 0x3D];
            let mut hdr = Vec::new();
            hdr.push(0x80 | OP_BINARY);
            if payload.len() <= 125 {
                hdr.push(0x80 | (payload.len() as u8));
            } else {
                hdr.push(0x80 | 126);
                hdr.extend_from_slice(&(payload.len() as u16).to_be_bytes());
            }
            hdr.extend_from_slice(&mask);
            let mut masked = payload.to_vec();
            for (i, b) in masked.iter_mut().enumerate() {
                *b ^= mask[i & 3];
            }
            self.writer.write_all(&hdr).unwrap();
            self.writer.write_all(&masked).unwrap();
            self.writer.flush().unwrap();
        }

        fn read_binary(&mut self) -> Vec<u8> {
            let mut hdr = [0u8; 2];
            self.reader.read_exact(&mut hdr).unwrap();
            assert_eq!(hdr[0] & 0x0F, OP_BINARY);
            let len7 = (hdr[1] & 0x7F) as usize;
            let len = if len7 <= 125 {
                len7
            } else if len7 == 126 {
                let mut ext = [0u8; 2];
                self.reader.read_exact(&mut ext).unwrap();
                u16::from_be_bytes(ext) as usize
            } else {
                panic!("unexpected 64-bit frame in test");
            };
            let mut buf = vec![0u8; len];
            self.reader.read_exact(&mut buf).unwrap();
            buf
        }
    }

    fn pump_client(
        ws: &mut TestWsClient,
        net: &mut InternetClient,
        id: &mut Identity,
        store: &Store,
        nick: &str,
        now: u64,
    ) -> Vec<InternetAction> {
        let frame = ws.read_binary();
        let actions = net.on_binary_frame(&frame, id, store, nick, now);
        for act in &actions {
            if let InternetAction::SendFrame(out) = act {
                ws.send_binary(out);
            }
        }
        actions
    }

    #[test]
    fn live_relay_offline_queue_delivery_receipt_and_cleanup() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let state = RelayState::new();
        let srv_state = state.clone();
        thread::spawn(move || serve(listener, srv_state));

        let now = now_secs();
        let mut alice_id = Identity::generate(now);
        let mut bob_id = Identity::generate(now);
        let alice_store = Store::open(temp_db("alice"), &crypto::random_bytes::<32>()).unwrap();
        let bob_store = Store::open(temp_db("bob"), &crypto::random_bytes::<32>()).unwrap();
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

        // Alice connects while Bob is OFFLINE.
        let mut alice_ws = TestWsClient::connect(addr);
        let mut alice_net = InternetClient::new();
        alice_net.on_socket_open();
        // Challenge -> Auth
        pump_client(&mut alice_ws, &mut alice_net, &mut alice_id, &alice_store, "Alice", now);
        // AuthOk -> Presence query
        pump_client(&mut alice_ws, &mut alice_net, &mut alice_id, &alice_store, "Alice", now);
        assert!(alice_net.is_connected());
        // Presence response (Bob offline)
        pump_client(&mut alice_ws, &mut alice_net, &mut alice_id, &alice_store, "Alice", now);
        assert!(!alice_net.is_contact_online(&bob_id.ed25519()));

        // Alice sends an encrypted message while Bob is offline.
        let (sent_msg, pkt) = send_text(
            &alice_id,
            &alice_store,
            "Alice",
            &bob_id.ed25519(),
            "offline internet message",
            now,
        )
        .unwrap();
        for act in alice_net.send_packet(bob_id.routing_id(), pkt) {
            if let InternetAction::SendFrame(out) = act {
                alice_ws.send_binary(&out);
            }
        }
        // Receive SendAck -> Alice marks Sent; relay temporarily holds 1 encrypted packet for Bob.
        pump_client(&mut alice_ws, &mut alice_net, &mut alice_id, &alice_store, "Alice", now);
        assert_eq!(
            alice_store.message(&sent_msg.id).unwrap().unwrap().status,
            Status::Sent
        );
        assert_eq!(state.queued_count_for(&bob_id.routing_id()), 1);

        // Bob connects later -> authenticates -> immediately receives Alice's queued envelope!
        let mut bob_ws = TestWsClient::connect(addr);
        let mut bob_net = InternetClient::new();
        bob_net.on_socket_open();
        pump_client(&mut bob_ws, &mut bob_net, &mut bob_id, &bob_store, "Bob", now);
        pump_client(&mut bob_ws, &mut bob_net, &mut bob_id, &bob_store, "Bob", now);
        assert!(bob_net.is_connected());
        assert_eq!(bob_net.last_queued_on_connect(), 1);

        // Bob receives Deliver (and Presence), decrypts, sends AckDelivery + encrypted E2E Receipt!
        let mut got_msg = false;
        for _ in 0..3 {
            let acts = pump_client(&mut bob_ws, &mut bob_net, &mut bob_id, &bob_store, "Bob", now);
            if acts.iter().any(|a| matches!(a, InternetAction::MessageReceived { .. })) {
                got_msg = true;
                break;
            }
        }
        assert!(got_msg);
        let bob_msgs = bob_store.messages(&alice_id.ed25519(), 10).unwrap();
        assert_eq!(bob_msgs.len(), 1);
        assert_eq!(bob_msgs[0].text, "offline internet message");

        // Alice receives Bob's encrypted delivery receipt over the live relay -> Status::Delivered!
        pump_client(&mut alice_ws, &mut alice_net, &mut alice_id, &alice_store, "Alice", now);
        assert_eq!(
            alice_store.message(&sent_msg.id).unwrap().unwrap().status,
            Status::Delivered
        );

        // Give relay a moment to process AckDelivery and verify temporary queues are wiped to 0!
        thread::sleep(Duration::from_millis(50));
        assert_eq!(state.queued_count_for(&bob_id.routing_id()), 0);
        assert_eq!(state.queued_count_for(&alice_id.routing_id()), 0);
    }

    #[test]
    fn relay_rejects_invalid_ed25519_auth_signature() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let state = RelayState::new();
        thread::spawn(move || serve(listener, state));

        let mut ws = TestWsClient::connect(addr);
        let challenge = ws.read_binary();
        assert!(matches!(
            protocol::decode::<RelayServerMsg>(&challenge).unwrap(),
            RelayServerMsg::Challenge { .. }
        ));

        let bad_auth = protocol::encode(&RelayClientMsg::Auth {
            ed25519: [0x11; 32],
            signature: vec![0x22; 64],
        });
        ws.send_binary(&bad_auth);
        let reply = ws.read_binary();
        assert!(matches!(
            protocol::decode::<RelayServerMsg>(&reply).unwrap(),
            RelayServerMsg::AuthError { .. }
        ));
    }
}
