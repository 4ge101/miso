//! Wire formats and the per-link transport.
//!
//! Layering (outermost first):
//! 1. BLE chunks: a byte stream split to the negotiated ATT MTU.
//! 2. Frames: `u16` big-endian length prefix + Noise transport message.
//! 3. Noise_NN link encryption (hides link traffic from passive radio sniffers).
//! 4. [`LinkMsg`]: hello / inventory / want / packet.
//! 5. [`MeshPacket`]: the relayable unit. Its `sealed` field is an HPKE envelope
//!    readable only by the recipient, containing a [`Sealed`] with an Olm message.
//!    Relays see only a random id, a hop counter, an expiry and padded ciphertext.
//! 6. [`Inner`]: the Olm plaintext (text or delivery receipt).

use serde::{de::DeserializeOwned, Deserialize, Serialize};

use crate::identity::SignedBundle;

pub const MAX_FRAME: usize = 16 * 1024;
/// Maximum binary WebSocket frame accepted by or sent to the internet relay.
pub const MAX_RELAY_FRAME: usize = 20 * 1024;
/// Maximum number of contact routing IDs checked in a single presence query.
pub const MAX_PRESENCE_QUERY: usize = 128;
/// Maximum number of hops a packet may travel.
pub const MAX_TTL: u8 = 7;
/// Packets older than this are dropped everywhere (seconds).
pub const MAX_PACKET_LIFETIME: u64 = 24 * 3600;
/// Tolerated clock skew between devices (seconds).
pub const CLOCK_SKEW: u64 = 15 * 60;
pub const MAX_IDS_PER_MSG: usize = 256;
pub const MAX_TEXT_BYTES: usize = 4096;
pub const MAX_NICKNAME_CHARS: usize = 32;
pub const MAX_FILENAME_CHARS: usize = 96;
pub const MAX_ATTACHMENT_CHUNK_BYTES: usize = 6 * 1024;
pub const MAX_ATTACHMENT_CHUNKS: u16 = 48;
pub const MAX_ATTACHMENT_BYTES: usize =
    MAX_ATTACHMENT_CHUNK_BYTES * (MAX_ATTACHMENT_CHUNKS as usize);
/// Largest envelope: 32-byte HPKE encapsulation + largest padding bucket + tag.
const MAX_SEALED: usize = 12 * 1024;
/// Smallest envelope: encapsulation + smallest padding bucket + tag.
const MIN_SEALED: usize = 32 + 512 + 16;

const NOISE_PARAMS: &str = "Noise_NN_25519_ChaChaPoly_SHA256";
const NOISE_PROLOGUE: &[u8] = b"MISO-link-v1";

pub type PacketId = [u8; 16];

#[derive(Debug, thiserror::Error, PartialEq, Eq)]
pub enum ProtocolError {
    #[error("frame too large or empty")]
    BadFrame,
    #[error("malformed message")]
    Malformed,
    #[error("link handshake failed")]
    Handshake,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct MeshPacket {
    pub id: PacketId,
    /// Remaining hops. Not authenticated; relays decrement it.
    pub ttl: u8,
    /// Unix seconds. Bound into the envelope AAD, so relays cannot extend it.
    pub expires_at: u64,
    /// HPKE envelope: 32-byte encapsulated key followed by ciphertext.
    pub sealed: Vec<u8>,
}

impl MeshPacket {
    /// Associated data binding the envelope to this packet's id and expiry.
    pub fn aad(&self) -> Vec<u8> {
        packet_aad(&self.id, self.expires_at)
    }

    /// Structural validation performed by every node before storing/forwarding.
    pub fn is_acceptable(&self, now: u64) -> bool {
        self.ttl >= 1
            && self.ttl <= MAX_TTL
            && self.expires_at > now
            && self.expires_at <= now + MAX_PACKET_LIFETIME + CLOCK_SKEW
            && self.sealed.len() >= MIN_SEALED
            && self.sealed.len() <= MAX_SEALED
    }
}

pub fn packet_aad(id: &PacketId, expires_at: u64) -> Vec<u8> {
    let mut aad = Vec::with_capacity(40);
    aad.extend_from_slice(b"MISO-packet-v1");
    aad.extend_from_slice(id);
    aad.extend_from_slice(&expires_at.to_be_bytes());
    aad
}

/// Public profile shown to nearby devices while discovery visibility is on.
#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Announce {
    pub bundle: SignedBundle,
    pub nickname: String,
}

/// Messages exchanged between two directly connected devices.
#[derive(Serialize, Deserialize, Clone, Debug)]
pub enum LinkMsg {
    /// First message on a link. `discovery_id` is random and rotates every few
    /// minutes; `announce` is omitted when the user is not visible to nearby devices.
    Hello {
        discovery_id: [u8; 8],
        announce: Option<Announce>,
    },
    /// Packet ids held for store-and-forward.
    Inventory {
        ids: Vec<PacketId>,
    },
    /// Ids from an inventory that the peer has not seen yet.
    Want {
        ids: Vec<PacketId>,
    },
    Packet(MeshPacket),
}

/// Binary WebSocket frames sent from a MISO client to the minimal internet relay.
///
/// The relay only ever receives opaque `MeshPacket` envelopes (HPKE + Olm encrypted)
/// and ephemeral challenge-response signatures proving ownership of a `RoutingId`.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub enum RelayClientMsg {
    /// Proves ownership of `routing_id_for_ed25519(ed25519)` by signing the server's nonce.
    Auth {
        ed25519: [u8; 32],
        signature: Vec<u8>,
    },
    /// Submits an end-to-end encrypted `MeshPacket` for routing to `recipient_routing_id`.
    Send {
        recipient_routing_id: [u8; 32],
        packet: MeshPacket,
    },
    /// Confirms the client received and stored/seen `packet_id` so the relay can delete it.
    AckDelivery {
        packet_id: PacketId,
    },
    /// Ephemeral online-presence check for known contact routing IDs.
    QueryPresence {
        routing_ids: Vec<[u8; 32]>,
    },
    Ping {
        ts: u64,
    },
}

/// Binary WebSocket frames sent from the minimal internet relay to a MISO client.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub enum RelayServerMsg {
    /// Fresh 32-byte random challenge issued immediately upon WebSocket connect.
    Challenge {
        nonce: [u8; 32],
        server_time: u64,
    },
    /// Authentication succeeded; queued offline packets will follow immediately.
    AuthOk {
        routing_id: [u8; 32],
        queued_count: u32,
    },
    AuthError {
        reason: String,
    },
    /// Relay accepted (or rejected) an outbound encrypted envelope.
    SendAck {
        packet_id: PacketId,
        accepted: bool,
        recipient_online: bool,
    },
    /// Delivers an end-to-end encrypted envelope addressed to this client's routing ID.
    Deliver {
        packet: MeshPacket,
    },
    /// Subset of queried contact routing IDs currently connected to the relay.
    Presence {
        online_routing_ids: Vec<[u8; 32]>,
    },
    Pong {
        ts: u64,
    },
    Error {
        code: u16,
        reason: String,
    },
}

/// Validates and trims a user-configured relay WebSocket URL (`wss://` or `ws://`).
pub fn sanitize_relay_url(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Some(String::new());
    }
    if trimmed.len() > 256 || trimmed.chars().any(|c| c.is_control() || c.is_whitespace()) {
        return None;
    }
    if trimmed.starts_with("wss://") || trimmed.starts_with("ws://") {
        let host_part = trimmed
            .strip_prefix("wss://")
            .or_else(|| trimmed.strip_prefix("ws://"))
            .unwrap_or("");
        if host_part.is_empty() || host_part.starts_with('/') {
            return None;
        }
        Some(trimmed.to_string())
    } else {
        None
    }
}

/// HPKE plaintext. Only the recipient can see who the sender is.
#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Sealed {
    /// Sender's signed bundle. Its Curve25519 key is authenticated by the Olm
    /// session (3DH); the bundle signature binds it to the Ed25519 key.
    pub bundle: SignedBundle,
    /// 0 = Olm pre-key message, 1 = Olm normal message.
    pub olm_type: u8,
    pub olm_body: Vec<u8>,
}

/// Olm plaintext.
#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Inner {
    /// Must equal the outer packet id (prevents re-wrapping an old message).
    pub id: PacketId,
    pub created_at: u64,
    pub nickname: String,
    pub body: Body,
}

#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq)]
pub enum MediaKind {
    Voice,
    Image,
    File,
}

#[derive(Serialize, Deserialize, Clone, Debug)]
pub enum Body {
    Text(String),
    Receipt(Vec<PacketId>),
    Reply {
        reply_to: PacketId,
        quote: String,
        text: String,
    },
    Edit {
        target_id: PacketId,
        new_text: String,
    },
    Delete {
        target_id: PacketId,
    },
    Reaction {
        target_id: PacketId,
        emoji: String,
        remove: bool,
    },
    MediaChunk {
        transfer_id: PacketId,
        kind: MediaKind,
        file_name: String,
        mime: String,
        total_size: u32,
        sha256: [u8; 32],
        duration_ms: u32,
        waveform: Vec<u8>,
        chunk_index: u16,
        total_chunks: u16,
        data: Vec<u8>,
    },
}

pub fn encode<T: Serialize>(value: &T) -> Vec<u8> {
    // Serialising our own in-memory structs into a Vec cannot fail.
    postcard::to_allocvec(value).expect("postcard serialisation")
}

pub fn decode<T: DeserializeOwned>(bytes: &[u8]) -> Result<T, ProtocolError> {
    postcard::from_bytes(bytes).map_err(|_| ProtocolError::Malformed)
}

/// Removes control characters and limits length of a user-chosen nickname.
pub fn sanitize_nickname(raw: &str) -> String {
    raw.chars()
        .filter(|c| !c.is_control())
        .take(MAX_NICKNAME_CHARS)
        .collect::<String>()
        .trim()
        .to_string()
}

/// Sanitizes and truncates a quoted reply snippet.
pub fn sanitize_quote(raw: &str) -> String {
    raw.chars()
        .map(|c| if c.is_control() { ' ' } else { c })
        .take(160)
        .collect::<String>()
        .trim()
        .to_string()
}

/// Validates a short reaction token (emoji or short symbol, up to 16 UTF-8 bytes).
pub fn sanitize_emoji(raw: &str) -> Option<String> {
    let clean: String = raw
        .chars()
        .filter(|c| !c.is_control() && !c.is_whitespace())
        .collect();
    if clean.is_empty() || clean.len() > 16 {
        None
    } else {
        Some(clean)
    }
}

/// Removes path separators and control characters from an attachment filename.
pub fn sanitize_filename(raw: &str) -> String {
    let cleaned: String = raw
        .chars()
        .filter(|c| !c.is_control() && *c != '/' && *c != '\\')
        .take(MAX_FILENAME_CHARS)
        .collect::<String>()
        .trim()
        .to_string();
    if cleaned.is_empty() {
        "attachment".to_string()
    } else {
        cleaned
    }
}

/// Splits a frame payload into BLE-sized chunks (with the length prefix).
pub fn encode_frame(payload: &[u8], max_chunk: usize) -> Vec<Vec<u8>> {
    debug_assert!(!payload.is_empty() && payload.len() <= u16::MAX as usize);
    let mut stream = Vec::with_capacity(payload.len() + 2);
    stream.extend_from_slice(&(payload.len() as u16).to_be_bytes());
    stream.extend_from_slice(payload);
    stream
        .chunks(max_chunk.max(1))
        .map(<[u8]>::to_vec)
        .collect()
}

/// Reassembles length-prefixed frames from an ordered byte stream.
#[derive(Default)]
pub struct FrameReader {
    buf: Vec<u8>,
}

impl FrameReader {
    pub fn push(&mut self, data: &[u8]) -> Result<Vec<Vec<u8>>, ProtocolError> {
        self.buf.extend_from_slice(data);
        let mut frames = Vec::new();
        loop {
            if self.buf.len() < 2 {
                break;
            }
            let len = u16::from_be_bytes([self.buf[0], self.buf[1]]) as usize;
            if len == 0 || len > MAX_FRAME + 64 {
                self.buf.clear();
                return Err(ProtocolError::BadFrame);
            }
            if self.buf.len() < len + 2 {
                break;
            }
            frames.push(self.buf[2..len + 2].to_vec());
            self.buf.drain(..len + 2);
        }
        Ok(frames)
    }
}

/// Noise_NN state for one BLE link.
pub enum LinkCipher {
    Handshake(Box<snow::HandshakeState>),
    Transport(Box<snow::TransportState>),
}

impl LinkCipher {
    pub fn new(initiator: bool) -> Self {
        let builder = snow::Builder::new(NOISE_PARAMS.parse().expect("valid noise params"))
            .prologue(NOISE_PROLOGUE)
            .expect("prologue");
        let hs = if initiator {
            builder.build_initiator()
        } else {
            builder.build_responder()
        }
        .expect("noise builder");
        LinkCipher::Handshake(Box::new(hs))
    }

    pub fn is_ready(&self) -> bool {
        matches!(self, LinkCipher::Transport(_))
    }

    /// Produces the next handshake message, if it is our turn.
    pub fn write_handshake(&mut self) -> Result<Option<Vec<u8>>, ProtocolError> {
        let LinkCipher::Handshake(hs) = self else {
            return Ok(None);
        };
        if !hs.is_my_turn() {
            return Ok(None);
        }
        let mut buf = vec![0u8; 256];
        let n = hs
            .write_message(&[], &mut buf)
            .map_err(|_| ProtocolError::Handshake)?;
        buf.truncate(n);
        self.maybe_finish()?;
        Ok(Some(buf))
    }

    pub fn read_handshake(&mut self, msg: &[u8]) -> Result<(), ProtocolError> {
        let LinkCipher::Handshake(hs) = self else {
            return Err(ProtocolError::Handshake);
        };
        let mut buf = vec![0u8; 256];
        hs.read_message(msg, &mut buf)
            .map_err(|_| ProtocolError::Handshake)?;
        self.maybe_finish()
    }

    fn maybe_finish(&mut self) -> Result<(), ProtocolError> {
        let finished = matches!(self, LinkCipher::Handshake(hs) if hs.is_handshake_finished());
        if finished {
            let old = std::mem::replace(self, LinkCipher::new(true));
            if let LinkCipher::Handshake(hs) = old {
                let ts = hs
                    .into_transport_mode()
                    .map_err(|_| ProtocolError::Handshake)?;
                *self = LinkCipher::Transport(Box::new(ts));
            }
        }
        Ok(())
    }

    pub fn encrypt(&mut self, plaintext: &[u8]) -> Result<Vec<u8>, ProtocolError> {
        let LinkCipher::Transport(ts) = self else {
            return Err(ProtocolError::Handshake);
        };
        let mut buf = vec![0u8; plaintext.len() + 16];
        let n = ts
            .write_message(plaintext, &mut buf)
            .map_err(|_| ProtocolError::Malformed)?;
        buf.truncate(n);
        Ok(buf)
    }

    pub fn decrypt(&mut self, ciphertext: &[u8]) -> Result<Vec<u8>, ProtocolError> {
        let LinkCipher::Transport(ts) = self else {
            return Err(ProtocolError::Handshake);
        };
        let mut buf = vec![0u8; ciphertext.len()];
        let n = ts
            .read_message(ciphertext, &mut buf)
            .map_err(|_| ProtocolError::Malformed)?;
        buf.truncate(n);
        Ok(buf)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn frames_reassemble_across_arbitrary_chunk_boundaries() {
        let payloads: Vec<Vec<u8>> = (1..40).map(|n| vec![n as u8; n * 37]).collect();
        let mut stream = Vec::new();
        for p in &payloads {
            for c in encode_frame(p, 20) {
                assert!(c.len() <= 20);
                stream.extend(c);
            }
        }
        let mut reader = FrameReader::default();
        let mut out = Vec::new();
        for piece in stream.chunks(7) {
            out.extend(reader.push(piece).unwrap());
        }
        assert_eq!(out, payloads);
    }

    #[test]
    fn oversized_or_empty_frames_are_rejected() {
        let mut reader = FrameReader::default();
        assert_eq!(reader.push(&[0xff, 0xff, 1]), Err(ProtocolError::BadFrame));
        let mut reader = FrameReader::default();
        assert_eq!(reader.push(&[0, 0]), Err(ProtocolError::BadFrame));
    }

    #[test]
    fn noise_link_roundtrip_and_replay_rejected() {
        let mut a = LinkCipher::new(true);
        let mut b = LinkCipher::new(false);
        assert!(b.write_handshake().unwrap().is_none());
        let m1 = a.write_handshake().unwrap().unwrap();
        b.read_handshake(&m1).unwrap();
        let m2 = b.write_handshake().unwrap().unwrap();
        a.read_handshake(&m2).unwrap();
        assert!(a.is_ready() && b.is_ready());

        let c1 = a.encrypt(b"hello").unwrap();
        assert_eq!(b.decrypt(&c1).unwrap(), b"hello");
        // Replaying a transport message fails (nonce already used).
        assert!(b.decrypt(&c1).is_err());
        let mut c2 = a.encrypt(b"world").unwrap();
        c2[0] ^= 1;
        assert!(b.decrypt(&c2).is_err());
    }

    #[test]
    fn malformed_link_messages_do_not_panic() {
        for len in 0..200 {
            let junk: Vec<u8> = (0..len).map(|i| (i * 31 % 251) as u8).collect();
            let _ = decode::<LinkMsg>(&junk);
            let _ = decode::<Sealed>(&junk);
            let _ = decode::<Inner>(&junk);
        }
    }

    #[test]
    fn nickname_sanitisation() {
        assert_eq!(sanitize_nickname("  a\u{0}b\n "), "ab");
        assert_eq!(sanitize_nickname(&"x".repeat(100)).chars().count(), 32);
    }
}
