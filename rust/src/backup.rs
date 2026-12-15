//! Passphrase-protected encrypted backup export and restoration.
//!
//! File layout (`MISO-BACKUP-V1`):
//! ```text
//! [0..8]   magic = "MISOBKP1"
//! [8..12]  argon2 m_cost_kib (u32 BE)
//! [12..16] argon2 t_cost     (u32 BE)
//! [16..20] argon2 p_cost     (u32 BE)
//! [20..36] 16-byte random salt
//! [36..]   XChaCha20-Poly1305(key, nonce || ct || tag, aad = header[0..36])
//! ```
//!
//! There is no server-side recovery: losing both the original device and the
//! backup (or forgetting its passphrase) permanently destroys access to the
//! identity and message history.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};
use zeroize::Zeroizing;

use crate::crypto::{self, KdfParams};
use crate::identity::Identity;
use crate::protocol::{sanitize_nickname, PacketId};
use crate::storage::{
    AppPrefs, AppPrefsV2, Contact, ContactPrefs, MessageMeta, ReplyMeta, Store, StoreError,
    StoredMessage,
};

const MAGIC: &[u8; 8] = b"MISOBKP1";
const HEADER_LEN: usize = 8 + 4 + 4 + 4 + 16;
const PAYLOAD_VERSION_V1: u32 = 1;
const PAYLOAD_VERSION_V2: u32 = 2;
const PAYLOAD_VERSION_V3: u32 = 3;
pub const MIN_PASSPHRASE_CHARS: usize = 10;

#[derive(Debug, thiserror::Error)]
pub enum BackupError {
    #[error("passphrase must be at least {MIN_PASSPHRASE_CHARS} characters")]
    WeakPassphrase,
    #[error("backup file is not a valid MISO backup")]
    InvalidFormat,
    #[error("wrong passphrase or corrupted backup")]
    AuthenticationFailed,
    #[error("unsupported backup version")]
    UnsupportedVersion,
    #[error("storage error: {0}")]
    Store(#[from] StoreError),
}

#[derive(Serialize, Deserialize)]
struct BackupPayloadV1 {
    version: u32,
    created_at: u64,
    nickname: String,
    identity_secret: Vec<u8>,
    contacts: Vec<Contact>,
    messages: Vec<StoredMessage>,
    sessions: Vec<([u8; 32], Vec<u8>)>,
}

#[derive(Serialize, Deserialize)]
struct BackupPayloadV2 {
    version: u32,
    created_at: u64,
    nickname: String,
    identity_secret: Vec<u8>,
    contacts: Vec<Contact>,
    messages: Vec<StoredMessage>,
    sessions: Vec<([u8; 32], Vec<u8>)>,
    app_prefs: AppPrefsV2,
    contact_prefs: BTreeMap<[u8; 32], ContactPrefs>,
    reply_meta: BTreeMap<PacketId, ReplyMeta>,
    msg_meta: BTreeMap<PacketId, MessageMeta>,
}

#[derive(Serialize, Deserialize)]
struct BackupPayloadV3 {
    version: u32,
    created_at: u64,
    nickname: String,
    identity_secret: Vec<u8>,
    contacts: Vec<Contact>,
    messages: Vec<StoredMessage>,
    sessions: Vec<([u8; 32], Vec<u8>)>,
    app_prefs: AppPrefs,
    contact_prefs: BTreeMap<[u8; 32], ContactPrefs>,
    reply_meta: BTreeMap<PacketId, ReplyMeta>,
    msg_meta: BTreeMap<PacketId, MessageMeta>,
}

/// Exports the full local state (identity, contacts, sessions, messages) into
/// an authenticated, Argon2id-protected byte blob.
pub fn export_backup(
    identity: &Identity,
    store: &Store,
    nickname: &str,
    passphrase: &str,
    now: u64,
) -> Result<Vec<u8>, BackupError> {
    export_with_params(
        identity,
        store,
        nickname,
        passphrase,
        now,
        KdfParams::BACKUP,
    )
}

pub(crate) fn export_with_params(
    identity: &Identity,
    store: &Store,
    nickname: &str,
    passphrase: &str,
    now: u64,
    params: KdfParams,
) -> Result<Vec<u8>, BackupError> {
    if passphrase.chars().count() < MIN_PASSPHRASE_CHARS {
        return Err(BackupError::WeakPassphrase);
    }

    let contacts = store.contacts()?;
    let messages = store.all_messages()?;
    let mut sessions = Vec::new();
    for c in &contacts {
        if let Some(s) = store.sessions(&c.bundle.ed25519)? {
            sessions.push((c.bundle.ed25519, s.to_vec()));
        }
    }

    let app_prefs = store.app_prefs()?;
    let contact_prefs = store.contact_prefs_map()?;
    let reply_meta = store.reply_meta_map()?;
    let msg_meta = store.msg_meta_map()?;

    let payload = BackupPayloadV3 {
        version: PAYLOAD_VERSION_V3,
        created_at: now,
        nickname: sanitize_nickname(nickname),
        identity_secret: identity.to_secret_bytes().to_vec(),
        contacts,
        messages,
        sessions,
        app_prefs,
        contact_prefs,
        reply_meta,
        msg_meta,
    };
    let plain = Zeroizing::new(postcard::to_allocvec(&payload).expect("backup serialisation"));

    let salt = crypto::random_bytes::<16>();
    let mut header = [0u8; HEADER_LEN];
    header[0..8].copy_from_slice(MAGIC);
    header[8..12].copy_from_slice(&params.m_cost_kib.to_be_bytes());
    header[12..16].copy_from_slice(&params.t_cost.to_be_bytes());
    header[16..20].copy_from_slice(&params.p_cost.to_be_bytes());
    header[20..36].copy_from_slice(&salt);

    let key = crypto::derive_backup_key(passphrase.as_bytes(), &salt, params)
        .map_err(|_| BackupError::InvalidFormat)?;
    let ct = crypto::seal_xchacha(&key, &header, &plain);

    let mut out = Vec::with_capacity(HEADER_LEN + ct.len());
    out.extend_from_slice(&header);
    out.extend_from_slice(&ct);
    Ok(out)
}

/// Decrypts, validates, and atomically restores a backup into `store`,
/// replacing any prior local identity, contacts, sessions, and messages.
/// Returns the restored `(Identity, nickname)`.
pub fn restore_backup(
    store: &Store,
    blob: &[u8],
    passphrase: &str,
) -> Result<(Identity, String), BackupError> {
    if blob.len() < HEADER_LEN + 40 || &blob[0..8] != MAGIC {
        return Err(BackupError::InvalidFormat);
    }

    let params = KdfParams {
        m_cost_kib: u32::from_be_bytes(blob[8..12].try_into().unwrap()),
        t_cost: u32::from_be_bytes(blob[12..16].try_into().unwrap()),
        p_cost: u32::from_be_bytes(blob[16..20].try_into().unwrap()),
    };
    if !params.is_sane() {
        return Err(BackupError::InvalidFormat);
    }
    let mut salt = [0u8; 16];
    salt.copy_from_slice(&blob[20..36]);

    let key = crypto::derive_backup_key(passphrase.as_bytes(), &salt, params)
        .map_err(|_| BackupError::InvalidFormat)?;
    let plain = crypto::open_xchacha(&key, &blob[0..HEADER_LEN], &blob[HEADER_LEN..])
        .map_err(|_| BackupError::AuthenticationFailed)?;

    let (nickname, identity_secret, contacts, messages, sessions, extra) =
        if let Ok(v3) = postcard::from_bytes::<BackupPayloadV3>(&plain) {
            if v3.version != PAYLOAD_VERSION_V3 {
                return Err(BackupError::UnsupportedVersion);
            }
            (
                v3.nickname,
                v3.identity_secret,
                v3.contacts,
                v3.messages,
                v3.sessions,
                Some((v3.app_prefs, v3.contact_prefs, v3.reply_meta, v3.msg_meta)),
            )
        } else if let Ok(v2) = postcard::from_bytes::<BackupPayloadV2>(&plain) {
            if v2.version != PAYLOAD_VERSION_V2 {
                return Err(BackupError::UnsupportedVersion);
            }
            let upgraded_prefs = AppPrefs {
                theme_mode: v2.app_prefs.theme_mode,
                accent_color_argb: v2.app_prefs.accent_color_argb,
                app_lock_enabled: v2.app_prefs.app_lock_enabled,
                app_lock_timeout_secs: v2.app_prefs.app_lock_timeout_secs,
                hide_notification_previews: v2.app_prefs.hide_notification_previews,
                notification_preview_mode: v2.app_prefs.notification_preview_mode,
                notifications_enabled: v2.app_prefs.notifications_enabled,
                default_disappearing_secs: v2.app_prefs.default_disappearing_secs,
                screenshot_protection: v2.app_prefs.screenshot_protection,
                invisible_mode: v2.app_prefs.invisible_mode,
                message_text_scale: v2.app_prefs.message_text_scale,
                haptics_enabled: v2.app_prefs.haptics_enabled,
                reduced_motion: v2.app_prefs.reduced_motion,
                last_backup_at: v2.app_prefs.last_backup_at,
                last_backup_size: v2.app_prefs.last_backup_size,
                ..AppPrefs::default()
            };
            (
                v2.nickname,
                v2.identity_secret,
                v2.contacts,
                v2.messages,
                v2.sessions,
                Some((upgraded_prefs, v2.contact_prefs, v2.reply_meta, v2.msg_meta)),
            )
        } else if let Ok(v1) = postcard::from_bytes::<BackupPayloadV1>(&plain) {
            if v1.version != PAYLOAD_VERSION_V1 {
                return Err(BackupError::UnsupportedVersion);
            }
            (
                v1.nickname,
                v1.identity_secret,
                v1.contacts,
                v1.messages,
                v1.sessions,
                None,
            )
        } else {
            return Err(BackupError::InvalidFormat);
        };

    let identity =
        Identity::from_secret_bytes(&identity_secret).ok_or(BackupError::InvalidFormat)?;
    for c in &contacts {
        if !c.bundle.verify() {
            return Err(BackupError::InvalidFormat);
        }
    }
    let nickname = sanitize_nickname(&nickname);

    // Wipe and repopulate cleanly.
    store.wipe()?;
    store.atomic(|s| {
        s.put_secret("identity", &identity.to_secret_bytes())?;
        s.put_meta("nickname", &nickname)?;
        for c in &contacts {
            s.put_contact(c)?;
        }
        for (ed, sess) in &sessions {
            s.put_sessions(ed, sess)?;
        }
        for m in &messages {
            s.insert_message(m)?;
        }
        if let Some((app_prefs, contact_prefs, reply_meta, msg_meta)) = &extra {
            s.set_app_prefs(app_prefs)?;
            s.put_meta("contact_prefs_v1", contact_prefs)?;
            s.put_meta("msg_replies_v1", reply_meta)?;
            s.put_meta("msg_meta_v1", msg_meta)?;
        }
        Ok(())
    })?;

    Ok((identity, nickname))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::messages::{send_text, upsert_contact};
    use crate::storage::tests::temp_db;

    const FAST_KDF: KdfParams = KdfParams {
        m_cost_kib: 8 * 1024,
        t_cost: 1,
        p_cost: 1,
    };

    #[test]
    fn backup_export_and_restore_roundtrip() {
        let src_store = Store::open(temp_db(), &[1u8; 32]).unwrap();
        let alice = Identity::generate(100);
        let bob = Identity::generate(100);
        src_store
            .put_secret("identity", &alice.to_secret_bytes())
            .unwrap();
        upsert_contact(&src_store, &alice.ed25519(), bob.bundle(), "Bob", true, 100).unwrap();
        let (sent, _) = send_text(
            &alice,
            &src_store,
            "Alice",
            &bob.ed25519(),
            "secret plan",
            110,
        )
        .unwrap();

        let pass = "correct-horse-battery";
        let blob = export_with_params(&alice, &src_store, "Alice", pass, 120, FAST_KDF).unwrap();

        // Plaintext does not leak into backup file.
        assert!(!blob.windows(11).any(|w| w == b"secret plan"));

        // Restore onto a brand-new device with a different local master key.
        let dst_store = Store::open(temp_db(), &[9u8; 32]).unwrap();
        let (restored_id, restored_nick) = restore_backup(&dst_store, &blob, pass).unwrap();
        assert_eq!(restored_nick, "Alice");
        assert_eq!(restored_id.ed25519(), alice.ed25519());
        assert_eq!(restored_id.curve25519(), alice.curve25519());
        assert_eq!(restored_id.bundle().mailbox, alice.bundle().mailbox);

        let contacts = dst_store.contacts().unwrap();
        assert_eq!(contacts.len(), 1);
        assert!(contacts[0].verified);
        let msgs = dst_store.messages(&bob.ed25519(), 10).unwrap();
        assert_eq!(msgs.len(), 1);
        assert_eq!(msgs[0].id, sent.id);
        assert_eq!(msgs[0].text, "secret plan");

        // Can continue messaging immediately after restore.
        assert!(send_text(
            &restored_id,
            &dst_store,
            &restored_nick,
            &bob.ed25519(),
            "after migration",
            200
        )
        .is_ok());
    }

    #[test]
    fn wrong_passphrase_tampering_and_weak_passphrase_rejected() {
        let store = Store::open(temp_db(), &[2u8; 32]).unwrap();
        let id = Identity::generate(10);
        assert!(matches!(
            export_with_params(&id, &store, "A", "short", 10, FAST_KDF),
            Err(BackupError::WeakPassphrase)
        ));

        let blob =
            export_with_params(&id, &store, "A", "strong-passphrase-1", 10, FAST_KDF).unwrap();
        let dst = Store::open(temp_db(), &[3u8; 32]).unwrap();

        assert!(matches!(
            restore_backup(&dst, &blob, "wrong-passphrase-1"),
            Err(BackupError::AuthenticationFailed)
        ));

        let mut tampered_header = blob.clone();
        tampered_header[25] ^= 1;
        assert!(matches!(
            restore_backup(&dst, &tampered_header, "strong-passphrase-1"),
            Err(BackupError::AuthenticationFailed)
        ));

        let mut tampered_ct = blob;
        let last = tampered_ct.len() - 1;
        tampered_ct[last] ^= 1;
        assert!(matches!(
            restore_backup(&dst, &tampered_ct, "strong-passphrase-1"),
            Err(BackupError::AuthenticationFailed)
        ));

        assert!(matches!(
            restore_backup(&dst, b"garbage", "strong-passphrase-1"),
            Err(BackupError::InvalidFormat)
        ));
    }
}
