//! End-to-end encrypted messaging using vodozemac Olm (3DH + Double Ratchet)
//! wrapped in RFC 9180 HPKE envelopes for anonymous store-and-forward relay.
//!
//! Security properties:
//! * Relays only see `MeshPacket` (`id`, `ttl`, `expires_at`, padded HPKE ciphertext).
//!   They cannot see the sender, the recipient, or message length (modulo padding buckets).
//! * Only the intended recipient can open the HPKE envelope using their `mailbox_secret`.
//! * Inside the HPKE envelope is a `Sealed` payload carrying the sender's `SignedBundle`
//!   and an Olm message (`PreKey` or `Normal`).
//! * The sender's `SignedBundle` is verified with Ed25519; its Curve25519 key is
//!   authenticated by Olm's 3DH / Double Ratchet; and the decrypted `Inner.id` must
//!   equal the outer `MeshPacket.id` (preventing re-wrapping or replay).
//! * Multiple Olm sessions per peer (up to `MAX_SESSIONS_PER_PEER`) are retained
//!   most-recently-used first to handle simultaneous session creation and out-of-order
//!   mesh delivery gracefully.

use sha2::{Digest, Sha256};
use vodozemac::olm::{OlmMessage, Session, SessionConfig, SessionPickle};
use vodozemac::Curve25519PublicKey;
use zeroize::Zeroizing;

use crate::crypto;
use crate::identity::{routing_id_for_ed25519, Identity, SignedBundle};
use crate::protocol::{
    self, Body, Inner, MediaKind, MeshPacket, PacketId, Sealed, CLOCK_SKEW, MAX_ATTACHMENT_BYTES,
    MAX_ATTACHMENT_CHUNKS, MAX_ATTACHMENT_CHUNK_BYTES, MAX_PACKET_LIFETIME, MAX_TEXT_BYTES,
    MAX_TTL,
};
use crate::storage::{
    Contact, ContactPrefs, MediaMeta, MessageMeta, PacketRoute, ReplyMeta, Status, Store,
    StoreError, StoredMessage,
};

fn store_own_packet(
    store: &Store,
    pkt: &MeshPacket,
    recipient_ed25519: &[u8; 32],
) -> Result<(), StoreError> {
    store.mark_seen(&pkt.id, pkt.expires_at)?;
    let raw = protocol::encode(pkt);
    store.put_packet(&pkt.id, pkt.expires_at, true, &raw)?;
    store.put_packet_route(
        &pkt.id,
        &PacketRoute {
            recipient_ed25519: *recipient_ed25519,
            routing_id: routing_id_for_ed25519(recipient_ed25519),
            relay_acked: false,
        },
    )?;
    Ok(())
}

/// Maximum Olm sessions kept per contact (handles simultaneous session initiation).
const MAX_SESSIONS_PER_PEER: usize = 4;

#[derive(Debug, thiserror::Error)]
pub enum MessageError {
    #[error("storage error: {0}")]
    Store(#[from] StoreError),
    #[error("crypto error: {0}")]
    Crypto(#[from] crypto::CryptoError),
    #[error("unknown contact")]
    UnknownContact,
    #[error("contact is blocked")]
    ContactBlocked,
    #[error("message is empty or exceeds size limit")]
    InvalidText,
    #[error("invalid peer key bundle")]
    InvalidBundle,
    #[error("Olm session error")]
    Session,
}

/// Outcome of inspecting a received `MeshPacket` against our local identity.
#[derive(Debug)]
pub enum OpenOutcome {
    /// Envelope could not be opened by our mailbox key (intended for someone else).
    NotForUs,
    /// Envelope was addressed to us, decrypted and processed.
    ForUs {
        /// Newly stored incoming message, if this packet contained a text/media message.
        message: Option<StoredMessage>,
        /// Outgoing delivery receipt packet to enqueue, if one should be sent.
        receipt_packet: Option<MeshPacket>,
        /// Message IDs marked as delivered by an incoming receipt.
        delivered_ids: Vec<PacketId>,
        /// True when an existing message was mutated (edit/delete/reaction/media chunk).
        conversation_updated: bool,
    },
    /// Envelope was addressed to us, from a blocked contact (silently dropped).
    Blocked,
    /// Envelope was addressed to us, but the inner Olm payload failed verification/decryption.
    InvalidInner,
}

fn load_sessions(store: &Store, peer_ed25519: &[u8; 32]) -> Result<Vec<Session>, MessageError> {
    let Some(bytes) = store.sessions(peer_ed25519)? else {
        return Ok(Vec::new());
    };
    let pickles: Vec<SessionPickle> =
        serde_json::from_slice(&bytes).map_err(|_| StoreError::Corrupt)?;
    Ok(pickles.into_iter().map(Session::from_pickle).collect())
}

fn save_sessions(
    store: &Store,
    peer_ed25519: &[u8; 32],
    sessions: &[Session],
) -> Result<(), MessageError> {
    let pickles: Vec<SessionPickle> = sessions
        .iter()
        .take(MAX_SESSIONS_PER_PEER)
        .map(Session::pickle)
        .collect();
    let bytes = Zeroizing::new(serde_json::to_vec(&pickles).expect("session pickle serialisation"));
    store.put_sessions(peer_ed25519, &bytes)?;
    Ok(())
}

/// Encrypts an `Inner` payload for `contact` and wraps it in an HPKE `MeshPacket`.
fn encrypt_for_contact(
    identity: &Identity,
    store: &Store,
    contact: &Contact,
    inner: &Inner,
    expires_at: u64,
) -> Result<MeshPacket, MessageError> {
    if !contact.bundle.verify() {
        return Err(MessageError::InvalidBundle);
    }

    let mut sessions = load_sessions(store, &contact.bundle.ed25519)?;
    if sessions.is_empty() {
        let their_id = Curve25519PublicKey::from_bytes(contact.bundle.curve25519);
        let their_otk = Curve25519PublicKey::from_bytes(contact.bundle.prekey);
        let session = identity
            .account()
            .create_outbound_session(SessionConfig::version_1(), their_id, their_otk)
            .map_err(|_| MessageError::Session)?;
        sessions.push(session);
    }

    let inner_bytes = Zeroizing::new(protocol::encode(inner));
    let olm_msg = sessions[0]
        .encrypt(&inner_bytes)
        .map_err(|_| MessageError::Session)?;
    let (olm_type, olm_body) = olm_msg.to_parts();

    let sealed_struct = Sealed {
        bundle: identity.bundle(),
        olm_type: olm_type as u8,
        olm_body,
    };
    let sealed_plain = Zeroizing::new(protocol::encode(&sealed_struct));
    let aad = protocol::packet_aad(&inner.id, expires_at);
    let sealed = crypto::seal_envelope(&contact.bundle.mailbox, &aad, &sealed_plain)?;

    save_sessions(store, &contact.bundle.ed25519, &sessions)?;

    Ok(MeshPacket {
        id: inner.id,
        ttl: MAX_TTL,
        expires_at,
        sealed,
    })
}

/// Creates, encrypts, and locally persists a new outgoing text message.
/// Returns both the stored message record and the ready-to-send `MeshPacket`.
pub fn send_text(
    identity: &Identity,
    store: &Store,
    local_nickname: &str,
    peer_ed25519: &[u8; 32],
    text: &str,
    now: u64,
) -> Result<(StoredMessage, MeshPacket), MessageError> {
    send_text_with_reply(
        identity,
        store,
        local_nickname,
        peer_ed25519,
        text,
        None,
        now,
    )
}

/// Creates, encrypts, and locally persists an outgoing text or reply message.
pub fn send_text_with_reply(
    identity: &Identity,
    store: &Store,
    local_nickname: &str,
    peer_ed25519: &[u8; 32],
    text: &str,
    reply: Option<(PacketId, String)>,
    now: u64,
) -> Result<(StoredMessage, MeshPacket), MessageError> {
    let trimmed = text.trim();
    if trimmed.is_empty() || trimmed.len() > MAX_TEXT_BYTES {
        return Err(MessageError::InvalidText);
    }

    let mut contacts = store.contacts()?;
    let contact = contacts
        .iter_mut()
        .find(|c| c.bundle.ed25519 == *peer_ed25519)
        .ok_or(MessageError::UnknownContact)?;
    if contact.blocked {
        return Err(MessageError::ContactBlocked);
    }

    let id: PacketId = crypto::random_bytes();
    let expires_at = now.saturating_add(MAX_PACKET_LIFETIME);
    let reply_meta = reply.map(|(reply_to, q)| ReplyMeta {
        reply_to_id: reply_to,
        quote: protocol::sanitize_quote(&q),
    });
    let body = match &reply_meta {
        Some(rm) => Body::Reply {
            reply_to: rm.reply_to_id,
            quote: rm.quote.clone(),
            text: trimmed.to_string(),
        },
        None => Body::Text(trimmed.to_string()),
    };
    let inner = Inner {
        id,
        created_at: now,
        nickname: protocol::sanitize_nickname(local_nickname),
        body,
    };

    let stored = StoredMessage {
        id,
        contact: *peer_ed25519,
        outgoing: true,
        text: trimmed.to_string(),
        sent_at: now,
        received_at: now,
        expires_at,
        status: Status::Pending,
    };

    contact.last_activity = contact.last_activity.max(now);
    let updated_contact = contact.clone();

    let packet = store.atomic(|s| {
        let pkt = encrypt_for_contact(identity, s, &updated_contact, &inner, expires_at)
            .map_err(|_| StoreError::Corrupt)?;
        s.insert_message(&stored)?;
        if let Some(rm) = reply_meta.clone() {
            s.put_reply_meta(&id, rm)?;
        }
        s.put_contact(&updated_contact)?;
        store_own_packet(s, &pkt, peer_ed25519)?;
        Ok(pkt)
    })?;

    Ok((stored, packet))
}

/// Edits an existing outgoing message and emits an authenticated `Body::Edit` packet.
pub fn send_edit(
    identity: &Identity,
    store: &Store,
    local_nickname: &str,
    peer_ed25519: &[u8; 32],
    target_id: PacketId,
    new_text: &str,
    now: u64,
) -> Result<(StoredMessage, MeshPacket), MessageError> {
    let trimmed = new_text.trim();
    if trimmed.is_empty() || trimmed.len() > MAX_TEXT_BYTES {
        return Err(MessageError::InvalidText);
    }

    let contacts = store.contacts()?;
    let contact = contacts
        .into_iter()
        .find(|c| c.bundle.ed25519 == *peer_ed25519)
        .ok_or(MessageError::UnknownContact)?;
    if contact.blocked {
        return Err(MessageError::ContactBlocked);
    }

    let mut msg = store
        .message(&target_id)?
        .ok_or(MessageError::InvalidText)?;
    if !msg.outgoing || msg.contact != *peer_ed25519 {
        return Err(MessageError::InvalidText);
    }
    let mut meta = store.msg_meta(&target_id)?.unwrap_or_default();
    if meta.deleted {
        return Err(MessageError::InvalidText);
    }

    let pkt_id: PacketId = crypto::random_bytes();
    let expires_at = now.saturating_add(MAX_PACKET_LIFETIME);
    let inner = Inner {
        id: pkt_id,
        created_at: now,
        nickname: protocol::sanitize_nickname(local_nickname),
        body: Body::Edit {
            target_id,
            new_text: trimmed.to_string(),
        },
    };

    msg.text = trimmed.to_string();
    meta.edited_at = Some(now);

    let packet = store.atomic(|s| {
        let pkt = encrypt_for_contact(identity, s, &contact, &inner, expires_at)
            .map_err(|_| StoreError::Corrupt)?;
        s.update_message(&msg)?;
        s.put_msg_meta(&target_id, meta.clone())?;
        store_own_packet(s, &pkt, peer_ed25519)?;
        Ok(pkt)
    })?;

    Ok((msg, packet))
}

/// Marks an outgoing message as deleted locally and transmits an authenticated `Body::Delete` request.
pub fn send_delete(
    identity: &Identity,
    store: &Store,
    local_nickname: &str,
    peer_ed25519: &[u8; 32],
    target_id: PacketId,
    now: u64,
) -> Result<MeshPacket, MessageError> {
    let contacts = store.contacts()?;
    let contact = contacts
        .into_iter()
        .find(|c| c.bundle.ed25519 == *peer_ed25519)
        .ok_or(MessageError::UnknownContact)?;
    if contact.blocked {
        return Err(MessageError::ContactBlocked);
    }

    let mut msg = store
        .message(&target_id)?
        .ok_or(MessageError::InvalidText)?;
    if !msg.outgoing || msg.contact != *peer_ed25519 {
        return Err(MessageError::InvalidText);
    }
    let mut meta = store.msg_meta(&target_id)?.unwrap_or_default();
    if let Some(media) = meta.media.take() {
        let _ = store.delete_attachment(&media.transfer_id);
    }
    meta.deleted = true;
    meta.pinned = false;
    msg.text = "Message deleted".to_string();

    let pkt_id: PacketId = crypto::random_bytes();
    let expires_at = now.saturating_add(MAX_PACKET_LIFETIME);
    let inner = Inner {
        id: pkt_id,
        created_at: now,
        nickname: protocol::sanitize_nickname(local_nickname),
        body: Body::Delete { target_id },
    };

    let packet = store.atomic(|s| {
        let pkt = encrypt_for_contact(identity, s, &contact, &inner, expires_at)
            .map_err(|_| StoreError::Corrupt)?;
        s.update_message(&msg)?;
        s.put_msg_meta(&target_id, meta.clone())?;
        store_own_packet(s, &pkt, peer_ed25519)?;
        Ok(pkt)
    })?;

    Ok(packet)
}

/// Toggles an authenticated emoji reaction on a message in a conversation.
pub fn send_reaction(
    identity: &Identity,
    store: &Store,
    local_nickname: &str,
    peer_ed25519: &[u8; 32],
    target_id: PacketId,
    emoji: &str,
    now: u64,
) -> Result<MeshPacket, MessageError> {
    let clean_emoji = protocol::sanitize_emoji(emoji).ok_or(MessageError::InvalidText)?;

    let contacts = store.contacts()?;
    let contact = contacts
        .into_iter()
        .find(|c| c.bundle.ed25519 == *peer_ed25519)
        .ok_or(MessageError::UnknownContact)?;
    if contact.blocked {
        return Err(MessageError::ContactBlocked);
    }

    let msg = store
        .message(&target_id)?
        .ok_or(MessageError::InvalidText)?;
    if msg.contact != *peer_ed25519 {
        return Err(MessageError::InvalidText);
    }

    let mut meta = store.msg_meta(&target_id)?.unwrap_or_default();
    if meta.deleted {
        return Err(MessageError::InvalidText);
    }

    let entry = meta.reactions.entry(clean_emoji.clone()).or_default();
    let remove = if let Some(pos) = entry.iter().position(|r| r == "me") {
        entry.remove(pos);
        if entry.is_empty() {
            meta.reactions.remove(&clean_emoji);
        }
        true
    } else {
        entry.push("me".to_string());
        false
    };

    let pkt_id: PacketId = crypto::random_bytes();
    let expires_at = now.saturating_add(MAX_PACKET_LIFETIME);
    let inner = Inner {
        id: pkt_id,
        created_at: now,
        nickname: protocol::sanitize_nickname(local_nickname),
        body: Body::Reaction {
            target_id,
            emoji: clean_emoji,
            remove,
        },
    };

    let packet = store.atomic(|s| {
        let pkt = encrypt_for_contact(identity, s, &contact, &inner, expires_at)
            .map_err(|_| StoreError::Corrupt)?;
        s.put_msg_meta(&target_id, meta.clone())?;
        store_own_packet(s, &pkt, peer_ed25519)?;
        Ok(pkt)
    })?;

    Ok(packet)
}

/// Encrypts and chunks an attachment (voice note, image, or file) for recipient-only mesh delivery.
#[allow(clippy::too_many_arguments)]
pub fn send_media(
    identity: &Identity,
    store: &Store,
    local_nickname: &str,
    peer_ed25519: &[u8; 32],
    kind: MediaKind,
    file_name: &str,
    mime: &str,
    duration_ms: u32,
    waveform: &[u8],
    data: &[u8],
    now: u64,
) -> Result<(StoredMessage, Vec<MeshPacket>), MessageError> {
    if data.is_empty() || data.len() > MAX_ATTACHMENT_BYTES {
        return Err(MessageError::InvalidText);
    }
    let clean_name = protocol::sanitize_filename(file_name);
    let clean_mime: String = mime
        .chars()
        .filter(|c| !c.is_control() && !c.is_whitespace())
        .take(64)
        .collect();
    let clean_mime = if clean_mime.is_empty() {
        "application/octet-stream".to_string()
    } else {
        clean_mime
    };
    let clean_wave: Vec<u8> = waveform.iter().copied().take(64).collect();

    let mut contacts = store.contacts()?;
    let contact = contacts
        .iter_mut()
        .find(|c| c.bundle.ed25519 == *peer_ed25519)
        .ok_or(MessageError::UnknownContact)?;
    if contact.blocked {
        return Err(MessageError::ContactBlocked);
    }

    let digest = Sha256::digest(data);
    let mut sha256 = [0u8; 32];
    sha256.copy_from_slice(&digest);

    let chunks: Vec<&[u8]> = data.chunks(MAX_ATTACHMENT_CHUNK_BYTES).collect();
    if chunks.is_empty() || chunks.len() > usize::from(MAX_ATTACHMENT_CHUNKS) {
        return Err(MessageError::InvalidText);
    }
    let total_chunks = chunks.len() as u16;
    let transfer_id: PacketId = crypto::random_bytes();
    let expires_at = now.saturating_add(MAX_PACKET_LIFETIME);

    let caption = match kind {
        MediaKind::Voice => format!("Voice message ({}s)", (duration_ms / 1000).max(1)),
        MediaKind::Image => clean_name.clone(),
        MediaKind::File => clean_name.clone(),
    };

    let stored = StoredMessage {
        id: transfer_id,
        contact: *peer_ed25519,
        outgoing: true,
        text: caption,
        sent_at: now,
        received_at: now,
        expires_at,
        status: Status::Pending,
    };

    let meta = MessageMeta {
        media: Some(MediaMeta {
            transfer_id,
            kind,
            file_name: clean_name.clone(),
            mime: clean_mime.clone(),
            total_size: data.len() as u32,
            sha256,
            duration_ms,
            waveform: clean_wave.clone(),
            received_chunks: total_chunks,
            total_chunks,
            verified: true,
        }),
        ..MessageMeta::default()
    };

    contact.last_activity = contact.last_activity.max(now);
    let updated_contact = contact.clone();
    let clean_nick = protocol::sanitize_nickname(local_nickname);

    let packets = store.atomic(|s| {
        s.put_attachment(&transfer_id, data)?;
        s.insert_message(&stored)?;
        s.put_msg_meta(&transfer_id, meta.clone())?;
        s.put_contact(&updated_contact)?;

        let mut pkts = Vec::with_capacity(chunks.len());
        for (idx, chunk_bytes) in chunks.iter().enumerate() {
            // First chunk reuses transfer_id as packet_id so delivery receipts update message status cleanly.
            let pkt_id = if idx == 0 {
                transfer_id
            } else {
                crypto::random_bytes()
            };
            let inner = Inner {
                id: pkt_id,
                created_at: now,
                nickname: clean_nick.clone(),
                body: Body::MediaChunk {
                    transfer_id,
                    kind,
                    file_name: clean_name.clone(),
                    mime: clean_mime.clone(),
                    total_size: data.len() as u32,
                    sha256,
                    duration_ms,
                    waveform: if idx == 0 {
                        clean_wave.clone()
                    } else {
                        Vec::new()
                    },
                    chunk_index: idx as u16,
                    total_chunks,
                    data: chunk_bytes.to_vec(),
                },
            };
            let pkt = encrypt_for_contact(identity, s, &updated_contact, &inner, expires_at)
                .map_err(|_| StoreError::Corrupt)?;
            store_own_packet(s, &pkt, peer_ed25519)?;
            pkts.push(pkt);
        }
        Ok(pkts)
    })?;

    Ok((stored, packets))
}

/// Attempts to open a `MeshPacket` with our local identity.
///
/// If the packet is not addressed to us, returns `OpenOutcome::NotForUs` without
/// touching any session or message state.
pub fn try_receive(
    identity: &mut Identity,
    store: &Store,
    local_nickname: &str,
    packet: &MeshPacket,
    now: u64,
) -> Result<OpenOutcome, MessageError> {
    let aad = packet.aad();
    let Some(sealed_bytes) = crypto::open_envelope(identity.mailbox_secret(), &aad, &packet.sealed)
    else {
        return Ok(OpenOutcome::NotForUs);
    };

    let Ok(sealed) = protocol::decode::<Sealed>(&sealed_bytes) else {
        return Ok(OpenOutcome::InvalidInner);
    };
    if !sealed.bundle.verify() {
        return Ok(OpenOutcome::InvalidInner);
    }
    // Reject packets claiming to come from our own identity key.
    if sealed.bundle.ed25519 == identity.ed25519() {
        return Ok(OpenOutcome::InvalidInner);
    }

    let sender_ed = sealed.bundle.ed25519;
    let sender_curve = Curve25519PublicKey::from_bytes(sealed.bundle.curve25519);

    let existing_contact = store
        .contacts()?
        .into_iter()
        .find(|c| c.bundle.ed25519 == sender_ed);

    if let Some(ref c) = existing_contact {
        if c.blocked {
            return Ok(OpenOutcome::Blocked);
        }
        // Prevent key-confusion: Ed25519 identity must stay bound to the same Curve25519 key.
        if c.bundle.curve25519 != sealed.bundle.curve25519 {
            return Ok(OpenOutcome::InvalidInner);
        }
    }

    let Ok(olm_msg) = OlmMessage::from_parts(usize::from(sealed.olm_type), &sealed.olm_body) else {
        return Ok(OpenOutcome::InvalidInner);
    };

    let mut sessions = load_sessions(store, &sender_ed)?;
    let decrypted = decrypt_olm(identity, &mut sessions, sender_curve, &olm_msg);

    let Some(inner_plain) = decrypted else {
        // Record undecryptable placeholder if this came from a known contact and we have a session mismatch.
        return Ok(OpenOutcome::InvalidInner);
    };

    let Ok(inner) = protocol::decode::<Inner>(&inner_plain) else {
        return Ok(OpenOutcome::InvalidInner);
    };

    // Bind inner id to outer packet id (defeats re-wrapping old ciphertexts under a fresh id).
    if inner.id != packet.id {
        return Ok(OpenOutcome::InvalidInner);
    }
    // Reject absurdly future-dated messages.
    if inner.created_at > now.saturating_add(CLOCK_SKEW) {
        return Ok(OpenOutcome::InvalidInner);
    }

    // Persist updated Olm sessions and account state (e.g. consumed keys).
    let sender_nick = protocol::sanitize_nickname(&inner.nickname);
    let mut contact = match existing_contact {
        Some(mut c) => {
            // Update prekey/mailbox if the sender's newer signed bundle rotated them.
            if sealed.bundle.prekey_created >= c.bundle.prekey_created {
                c.bundle = sealed.bundle.clone();
            }
            if !sender_nick.is_empty() && c.nickname.is_empty() {
                c.nickname = sender_nick;
            }
            c
        }
        None => Contact {
            bundle: sealed.bundle.clone(),
            nickname: sender_nick,
            verified: false,
            blocked: false,
            added_at: now,
            unread: 0,
            last_activity: now,
        },
    };

    match inner.body {
        Body::Text(text) => store_incoming_text(
            identity,
            store,
            local_nickname,
            packet,
            inner.id,
            inner.created_at,
            sender_ed,
            &mut contact,
            &mut sessions,
            &text,
            None,
            now,
        ),
        Body::Reply {
            reply_to,
            quote,
            text,
        } => {
            let meta = ReplyMeta {
                reply_to_id: reply_to,
                quote: protocol::sanitize_quote(&quote),
            };
            store_incoming_text(
                identity,
                store,
                local_nickname,
                packet,
                inner.id,
                inner.created_at,
                sender_ed,
                &mut contact,
                &mut sessions,
                &text,
                Some(meta),
                now,
            )
        }
        Body::Receipt(ids) => {
            store.put_contact(&contact)?;
            save_sessions(store, &sender_ed, &sessions)?;
            store.put_secret("identity", &identity.to_secret_bytes())?;

            let mut delivered = Vec::new();
            for mid in ids.into_iter().take(64) {
                if let Some(mut msg) = store.message(&mid)? {
                    if msg.outgoing && msg.contact == sender_ed && msg.status != Status::Delivered {
                        msg.status = Status::Delivered;
                        store.update_message(&msg)?;
                        store.delete_packet(&mid)?;
                        delivered.push(mid);
                    }
                }
            }
            Ok(OpenOutcome::ForUs {
                message: None,
                receipt_packet: None,
                delivered_ids: delivered,
                conversation_updated: false,
            })
        }
        Body::Edit {
            target_id,
            new_text,
        } => {
            store.put_contact(&contact)?;
            save_sessions(store, &sender_ed, &sessions)?;
            store.put_secret("identity", &identity.to_secret_bytes())?;

            let trimmed = new_text.trim();
            let mut updated = false;
            if !trimmed.is_empty() && trimmed.len() <= MAX_TEXT_BYTES {
                if let Some(mut msg) = store.message(&target_id)? {
                    // Only the original sender may edit their own incoming message.
                    if !msg.outgoing && msg.contact == sender_ed {
                        let mut meta = store.msg_meta(&target_id)?.unwrap_or_default();
                        if !meta.deleted {
                            msg.text = trimmed.to_string();
                            meta.edited_at = Some(now);
                            store.update_message(&msg)?;
                            store.put_msg_meta(&target_id, meta)?;
                            updated = true;
                        }
                    }
                }
            }
            Ok(OpenOutcome::ForUs {
                message: None,
                receipt_packet: None,
                delivered_ids: Vec::new(),
                conversation_updated: updated,
            })
        }
        Body::Delete { target_id } => {
            store.put_contact(&contact)?;
            save_sessions(store, &sender_ed, &sessions)?;
            store.put_secret("identity", &identity.to_secret_bytes())?;

            let mut updated = false;
            if let Some(mut msg) = store.message(&target_id)? {
                // Only the original sender may request deletion of their own message.
                if !msg.outgoing && msg.contact == sender_ed {
                    let mut meta = store.msg_meta(&target_id)?.unwrap_or_default();
                    if let Some(media) = meta.media.take() {
                        let _ = store.delete_attachment(&media.transfer_id);
                    }
                    meta.deleted = true;
                    meta.pinned = false;
                    msg.text = "Message deleted".to_string();
                    store.update_message(&msg)?;
                    store.put_msg_meta(&target_id, meta)?;
                    updated = true;
                }
            }
            Ok(OpenOutcome::ForUs {
                message: None,
                receipt_packet: None,
                delivered_ids: Vec::new(),
                conversation_updated: updated,
            })
        }
        Body::Reaction {
            target_id,
            emoji,
            remove,
        } => {
            store.put_contact(&contact)?;
            save_sessions(store, &sender_ed, &sessions)?;
            store.put_secret("identity", &identity.to_secret_bytes())?;

            let mut updated = false;
            if let Some(clean_emoji) = protocol::sanitize_emoji(&emoji) {
                if let Some(msg) = store.message(&target_id)? {
                    if msg.contact == sender_ed {
                        let mut meta = store.msg_meta(&target_id)?.unwrap_or_default();
                        if !meta.deleted {
                            let peer_key = sender_ed
                                .iter()
                                .map(|b| format!("{b:02x}"))
                                .collect::<String>();
                            let list = meta.reactions.entry(clean_emoji.clone()).or_default();
                            if remove {
                                list.retain(|r| r != &peer_key);
                                if list.is_empty() {
                                    meta.reactions.remove(&clean_emoji);
                                }
                            } else if !list.iter().any(|r| r == &peer_key) {
                                list.push(peer_key);
                            }
                            store.put_msg_meta(&target_id, meta)?;
                            updated = true;
                        }
                    }
                }
            }
            Ok(OpenOutcome::ForUs {
                message: None,
                receipt_packet: None,
                delivered_ids: Vec::new(),
                conversation_updated: updated,
            })
        }
        Body::MediaChunk {
            transfer_id,
            kind,
            file_name,
            mime,
            total_size,
            sha256,
            duration_ms,
            waveform,
            chunk_index,
            total_chunks,
            data,
        } => {
            if total_chunks == 0
                || total_chunks > MAX_ATTACHMENT_CHUNKS
                || chunk_index >= total_chunks
                || data.is_empty()
                || data.len() > MAX_ATTACHMENT_CHUNK_BYTES
                || (total_size as usize) > MAX_ATTACHMENT_BYTES
            {
                return Ok(OpenOutcome::InvalidInner);
            }

            let clean_name = protocol::sanitize_filename(&file_name);
            let clean_mime: String = mime
                .chars()
                .filter(|c| !c.is_control() && !c.is_whitespace())
                .take(64)
                .collect();
            let clean_wave: Vec<u8> = waveform.into_iter().take(64).collect();

            store.put_attachment_chunk(&transfer_id, chunk_index, &data)?;
            let received_chunks = store.attachment_chunk_count(&transfer_id)?;

            let mut verified = false;
            if received_chunks == total_chunks {
                if let Some(full_bytes) = store.reassemble_attachment(&transfer_id, total_chunks)? {
                    let actual_hash = Sha256::digest(&full_bytes);
                    if actual_hash[..] == sha256[..] && full_bytes.len() == total_size as usize {
                        store.put_attachment(&transfer_id, &full_bytes)?;
                        verified = true;
                    } else {
                        store.clear_attachment_chunks(&transfer_id)?;
                        return Ok(OpenOutcome::InvalidInner);
                    }
                }
            }

            let caption = match kind {
                MediaKind::Voice => format!("Voice message ({}s)", (duration_ms / 1000).max(1)),
                MediaKind::Image => clean_name.clone(),
                MediaKind::File => clean_name.clone(),
            };

            let stored = StoredMessage {
                id: transfer_id,
                contact: sender_ed,
                outgoing: false,
                text: caption,
                sent_at: inner.created_at,
                received_at: now,
                expires_at: packet.expires_at,
                status: Status::Received,
            };

            let inserted = store.insert_message(&stored)?;
            let mut meta = store.msg_meta(&transfer_id)?.unwrap_or_default();
            let prev_wave = meta
                .media
                .as_ref()
                .map(|m| m.waveform.clone())
                .unwrap_or_default();
            let wave = if !clean_wave.is_empty() {
                clean_wave
            } else {
                prev_wave
            };
            meta.media = Some(MediaMeta {
                transfer_id,
                kind,
                file_name: clean_name,
                mime: if clean_mime.is_empty() {
                    "application/octet-stream".into()
                } else {
                    clean_mime
                },
                total_size,
                sha256,
                duration_ms,
                waveform: wave,
                received_chunks,
                total_chunks,
                verified,
            });
            store.put_msg_meta(&transfer_id, meta)?;

            if inserted {
                contact.unread = contact.unread.saturating_add(1);
                contact.last_activity = contact.last_activity.max(now);
            }
            store.put_contact(&contact)?;
            save_sessions(store, &sender_ed, &sessions)?;
            store.put_secret("identity", &identity.to_secret_bytes())?;

            // Emit delivery receipt once all chunks are verified.
            let receipt_pkt = if verified {
                let receipt_id: PacketId = crypto::random_bytes();
                let receipt_exp = now.saturating_add(MAX_PACKET_LIFETIME);
                let receipt_inner = Inner {
                    id: receipt_id,
                    created_at: now,
                    nickname: protocol::sanitize_nickname(local_nickname),
                    body: Body::Receipt(vec![transfer_id]),
                };
                let rp =
                    encrypt_for_contact(identity, store, &contact, &receipt_inner, receipt_exp)
                        .ok();
                if let Some(ref pkt) = rp {
                    store_own_packet(store, pkt, &sender_ed)?;
                }
                rp
            } else {
                None
            };

            Ok(OpenOutcome::ForUs {
                message: inserted.then_some(stored),
                receipt_packet: receipt_pkt,
                delivered_ids: Vec::new(),
                conversation_updated: !inserted || verified,
            })
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn store_incoming_text(
    identity: &mut Identity,
    store: &Store,
    local_nickname: &str,
    packet: &MeshPacket,
    inner_id: PacketId,
    created_at: u64,
    sender_ed: [u8; 32],
    contact: &mut Contact,
    sessions: &mut [Session],
    text: &str,
    reply_meta: Option<ReplyMeta>,
    now: u64,
) -> Result<OpenOutcome, MessageError> {
    let trimmed = text.trim();
    if trimmed.is_empty() || trimmed.len() > MAX_TEXT_BYTES {
        return Ok(OpenOutcome::InvalidInner);
    }
    let stored = StoredMessage {
        id: inner_id,
        contact: sender_ed,
        outgoing: false,
        text: trimmed.to_string(),
        sent_at: created_at,
        received_at: now,
        expires_at: packet.expires_at,
        status: Status::Received,
    };

    let inserted = store.insert_message(&stored)?;
    if inserted {
        if let Some(rm) = reply_meta {
            store.put_reply_meta(&inner_id, rm)?;
        }
        contact.unread = contact.unread.saturating_add(1);
        contact.last_activity = contact.last_activity.max(now);
    }
    store.put_contact(contact)?;
    save_sessions(store, &sender_ed, sessions)?;
    store.put_secret("identity", &identity.to_secret_bytes())?;

    let receipt_id: PacketId = crypto::random_bytes();
    let receipt_exp = now.saturating_add(MAX_PACKET_LIFETIME);
    let receipt_inner = Inner {
        id: receipt_id,
        created_at: now,
        nickname: protocol::sanitize_nickname(local_nickname),
        body: Body::Receipt(vec![inner_id]),
    };
    let receipt_pkt =
        encrypt_for_contact(identity, store, contact, &receipt_inner, receipt_exp).ok();
    if let Some(ref pkt) = receipt_pkt {
        store_own_packet(store, pkt, &sender_ed)?;
    }

    Ok(OpenOutcome::ForUs {
        message: inserted.then_some(stored),
        receipt_packet: receipt_pkt,
        delivered_ids: Vec::new(),
        conversation_updated: false,
    })
}

/// Tries existing sessions (most-recently-used first) before falling back to
/// creating a new inbound Olm session from a `PreKeyMessage`.
fn decrypt_olm(
    identity: &mut Identity,
    sessions: &mut Vec<Session>,
    sender_curve: Curve25519PublicKey,
    msg: &OlmMessage,
) -> Option<Zeroizing<Vec<u8>>> {
    for idx in 0..sessions.len() {
        if let Ok(plain) = sessions[idx].decrypt(msg) {
            if idx != 0 {
                let s = sessions.remove(idx);
                sessions.insert(0, s);
            }
            return Some(Zeroizing::new(plain));
        }
    }

    if let OlmMessage::PreKey(prekey) = msg {
        // Never allow a replayed PreKeyMessage (using a reusable fallback prekey)
        // to spawn a duplicate session with an already-known session_id.
        let incoming_sid = prekey.session_id();
        if sessions.iter().any(|s| s.session_id() == incoming_sid) {
            return None;
        }
        if let Ok(result) = identity.account_mut().create_inbound_session(
            SessionConfig::version_1(),
            sender_curve,
            prekey,
        ) {
            sessions.insert(0, result.session);
            sessions.truncate(MAX_SESSIONS_PER_PEER);
            return Some(Zeroizing::new(result.plaintext));
        }
    }
    None
}

/// Adds or updates a contact from a verified `SignedBundle` (e.g., QR invite or BLE announce).
/// Refuses to overwrite an existing contact's Curve25519 key if the Ed25519 key matches.
pub fn upsert_contact(
    store: &Store,
    own_ed25519: &[u8; 32],
    bundle: SignedBundle,
    nickname: &str,
    verified: bool,
    now: u64,
) -> Result<Contact, MessageError> {
    if !bundle.verify() || bundle.ed25519 == *own_ed25519 {
        return Err(MessageError::InvalidBundle);
    }
    let clean_nick = protocol::sanitize_nickname(nickname);
    let existing = store
        .contacts()?
        .into_iter()
        .find(|c| c.bundle.ed25519 == bundle.ed25519);

    let contact = match existing {
        Some(mut c) => {
            if c.bundle.curve25519 != bundle.curve25519 {
                return Err(MessageError::InvalidBundle);
            }
            if bundle.prekey_created >= c.bundle.prekey_created {
                c.bundle = bundle;
            }
            if !clean_nick.is_empty() {
                c.nickname = clean_nick;
            }
            if verified {
                c.verified = true;
            }
            c
        }
        None => {
            let default_disappearing = store
                .app_prefs()
                .map(|p| p.default_disappearing_secs)
                .unwrap_or(0);
            if default_disappearing > 0 {
                let _ = store.set_contact_prefs(
                    &bundle.ed25519,
                    ContactPrefs {
                        disappearing_secs: default_disappearing,
                        ..ContactPrefs::default()
                    },
                );
            }
            Contact {
                bundle,
                nickname: clean_nick,
                verified,
                blocked: false,
                added_at: now,
                unread: 0,
                last_activity: now,
            }
        }
    };
    store.put_contact(&contact)?;
    Ok(contact)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::storage::tests::temp_db;

    fn setup_pair() -> (Identity, Store, Identity, Store) {
        let a_id = Identity::generate(100);
        let b_id = Identity::generate(100);
        let a_store = Store::open(temp_db(), &[1u8; 32]).unwrap();
        let b_store = Store::open(temp_db(), &[2u8; 32]).unwrap();
        upsert_contact(&a_store, &a_id.ed25519(), b_id.bundle(), "Bob", false, 100).unwrap();
        upsert_contact(
            &b_store,
            &b_id.ed25519(),
            a_id.bundle(),
            "Alice",
            false,
            100,
        )
        .unwrap();
        (a_id, a_store, b_id, b_store)
    }

    #[test]
    fn end_to_end_roundtrip_and_delivery_receipt() {
        let (mut a_id, a_store, mut b_id, b_store) = setup_pair();

        // Alice sends to Bob.
        let (sent, pkt) =
            send_text(&a_id, &a_store, "Alice", &b_id.ed25519(), "hello bob", 200).unwrap();
        assert_eq!(sent.status, Status::Pending);

        // An unrelated third party cannot open the packet.
        let mut c_id = Identity::generate(100);
        let c_store = Store::open(temp_db(), &[3u8; 32]).unwrap();
        assert!(matches!(
            try_receive(&mut c_id, &c_store, "Carol", &pkt, 201).unwrap(),
            OpenOutcome::NotForUs
        ));

        // Bob decrypts and produces a delivery receipt.
        let outcome = try_receive(&mut b_id, &b_store, "Bob", &pkt, 202).unwrap();
        let receipt = match outcome {
            OpenOutcome::ForUs {
                message: Some(m),
                receipt_packet: Some(r),
                ..
            } => {
                assert_eq!(m.text, "hello bob");
                assert_eq!(m.contact, a_id.ed25519());
                r
            }
            other => panic!("unexpected outcome: {other:?}"),
        };

        // Alice receives the delivery receipt -> message becomes Delivered.
        let r_outcome = try_receive(&mut a_id, &a_store, "Alice", &receipt, 203).unwrap();
        match r_outcome {
            OpenOutcome::ForUs { delivered_ids, .. } => assert_eq!(delivered_ids, vec![sent.id]),
            other => panic!("unexpected receipt outcome: {other:?}"),
        }
        assert_eq!(
            a_store.message(&sent.id).unwrap().unwrap().status,
            Status::Delivered
        );

        // Subsequent messages use ratcheted Normal Olm messages (forward secrecy).
        let (_, pkt2) =
            send_text(&a_id, &a_store, "Alice", &b_id.ed25519(), "second", 205).unwrap();
        let (_, pkt3) = send_text(&b_id, &b_store, "Bob", &a_id.ed25519(), "reply", 206).unwrap();
        assert!(matches!(
            try_receive(&mut b_id, &b_store, "Bob", &pkt2, 207).unwrap(),
            OpenOutcome::ForUs { message: Some(m), .. } if m.text == "second"
        ));
        assert!(matches!(
            try_receive(&mut a_id, &a_store, "Alice", &pkt3, 208).unwrap(),
            OpenOutcome::ForUs { message: Some(m), .. } if m.text == "reply"
        ));
    }

    #[test]
    fn replay_and_tampering_are_rejected() {
        let (a_id, a_store, mut b_id, b_store) = setup_pair();
        let (_, pkt) = send_text(&a_id, &a_store, "Alice", &b_id.ed25519(), "once", 200).unwrap();

        // First receive succeeds.
        assert!(matches!(
            try_receive(&mut b_id, &b_store, "Bob", &pkt, 201).unwrap(),
            OpenOutcome::ForUs {
                message: Some(_),
                ..
            }
        ));

        // Replaying the same Olm message fails decryption (ratchet moved forward).
        assert!(matches!(
            try_receive(&mut b_id, &b_store, "Bob", &pkt, 202).unwrap(),
            OpenOutcome::InvalidInner
        ));

        // Tampering with packet expiry (bound into HPKE AAD) fails envelope open.
        let mut tampered = pkt.clone();
        tampered.expires_at += 10;
        assert!(matches!(
            try_receive(&mut b_id, &b_store, "Bob", &tampered, 202).unwrap(),
            OpenOutcome::NotForUs
        ));

        // Tampering with sealed bytes fails envelope open.
        let mut tampered2 = pkt;
        let last = tampered2.sealed.len() - 1;
        tampered2.sealed[last] ^= 0xff;
        assert!(matches!(
            try_receive(&mut b_id, &b_store, "Bob", &tampered2, 202).unwrap(),
            OpenOutcome::NotForUs
        ));
    }

    #[test]
    fn blocked_contact_is_ignored_and_cannot_be_messaged() {
        let (a_id, a_store, mut b_id, b_store) = setup_pair();
        let (_, pkt) = send_text(&a_id, &a_store, "Alice", &b_id.ed25519(), "hi", 200).unwrap();

        let mut c = b_store
            .contacts()
            .unwrap()
            .into_iter()
            .find(|c| c.bundle.ed25519 == a_id.ed25519())
            .unwrap();
        c.blocked = true;
        b_store.put_contact(&c).unwrap();

        assert!(matches!(
            try_receive(&mut b_id, &b_store, "Bob", &pkt, 201).unwrap(),
            OpenOutcome::Blocked
        ));
        assert!(matches!(
            send_text(&b_id, &b_store, "Bob", &a_id.ed25519(), "nope", 202),
            Err(MessageError::ContactBlocked)
        ));
    }

    #[test]
    fn simultaneous_initiation_succeeds() {
        let (mut a_id, a_store, mut b_id, b_store) = setup_pair();
        let (_, p_ab) =
            send_text(&a_id, &a_store, "Alice", &b_id.ed25519(), "from A", 200).unwrap();
        let (_, p_ba) = send_text(&b_id, &b_store, "Bob", &a_id.ed25519(), "from B", 200).unwrap();

        assert!(matches!(
            try_receive(&mut b_id, &b_store, "Bob", &p_ab, 201).unwrap(),
            OpenOutcome::ForUs { message: Some(m), .. } if m.text == "from A"
        ));
        assert!(matches!(
            try_receive(&mut a_id, &a_store, "Alice", &p_ba, 201).unwrap(),
            OpenOutcome::ForUs { message: Some(m), .. } if m.text == "from B"
        ));
    }
}
