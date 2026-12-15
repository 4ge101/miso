//! Encrypted local storage on SQLite.
//!
//! Every sensitive value (identity keys, Olm sessions, contacts, nicknames,
//! message text, timestamps, delivery state) is stored as an
//! XChaCha20-Poly1305 ciphertext whose associated data binds it to its table
//! and primary key, so rows cannot be swapped or moved undetected. Lookup
//! keys for contacts are keyed HMACs, not public keys. The only plaintext
//! columns are random packet/message ids, expiry times of relayed packets,
//! an "own packet" flag and an insertion counter used for ordering.
//!
//! The 256-bit master key never touches disk unwrapped: on Android it is
//! wrapped by a non-exportable Android Keystore key. Destroying that key
//! renders every remaining byte of this database unreadable.

use std::collections::BTreeMap;
use std::path::Path;

use rusqlite::{params, Connection, OptionalExtension};
use serde::{de::DeserializeOwned, Deserialize, Serialize};
use zeroize::Zeroizing;

use crate::crypto::StoreKeys;
use crate::identity::SignedBundle;
use crate::protocol::{MediaKind, PacketId};

const SCHEMA_VERSION: i64 = 3;
const CANARY: &[u8] = b"MISO-db-canary-v1";
pub const DEFAULT_ACCENT_COLOR_ARGB: u32 = 0xFF8B5360;
/// Transport mode constants persisted in `AppPrefs::transport_mode`.
pub const TRANSPORT_MODE_INTERNET: u8 = 0;
pub const TRANSPORT_MODE_NEARBY: u8 = 1;

#[derive(Debug, thiserror::Error)]
pub enum StoreError {
    #[error("database error")]
    Sql(#[from] rusqlite::Error),
    #[error("database key does not match")]
    WrongKey,
    #[error("stored data failed authentication")]
    Corrupt,
    #[error("database was created by a newer version of MISO")]
    TooNew,
}

pub type Result<T> = std::result::Result<T, StoreError>;

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct Contact {
    pub bundle: SignedBundle,
    pub nickname: String,
    pub verified: bool,
    pub blocked: bool,
    pub added_at: u64,
    pub unread: u32,
    pub last_activity: u64,
}

#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq)]
pub enum Status {
    /// Waiting for a nearby device.
    Pending,
    /// Handed to at least one nearby device.
    Sent,
    /// The recipient confirmed receipt.
    Delivered,
    /// Expired before a delivery receipt arrived.
    Failed,
    Received,
    /// Arrived but could not be decrypted (e.g. after restoring a backup).
    Undecryptable,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct StoredMessage {
    pub id: PacketId,
    pub contact: [u8; 32],
    pub outgoing: bool,
    pub text: String,
    pub sent_at: u64,
    pub received_at: u64,
    pub expires_at: u64,
    pub status: Status,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq, Default)]
pub struct ContactPrefs {
    pub pinned: bool,
    pub archived: bool,
    pub muted: bool,
    /// Disappearing message lifetime in seconds (0 = disabled).
    pub disappearing_secs: u64,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
struct AppPrefsV1 {
    pub theme_mode: u8,
    pub app_lock_enabled: bool,
    pub hide_notification_previews: bool,
    pub notifications_enabled: bool,
    pub default_disappearing_secs: u64,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub(crate) struct AppPrefsV2 {
    pub theme_mode: u8,
    pub accent_color_argb: u32,
    pub app_lock_enabled: bool,
    pub app_lock_timeout_secs: u64,
    pub hide_notification_previews: bool,
    pub notification_preview_mode: u8,
    pub notifications_enabled: bool,
    pub default_disappearing_secs: u64,
    pub screenshot_protection: bool,
    pub invisible_mode: bool,
    pub message_text_scale: u8,
    pub haptics_enabled: bool,
    pub reduced_motion: bool,
    pub last_backup_at: u64,
    pub last_backup_size: u64,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct AppPrefs {
    /// 0 = System, 1 = Light, 2 = Dark
    pub theme_mode: u8,
    /// ARGB accent seed color (default Rosewood 0xFF8B5360).
    pub accent_color_argb: u32,
    pub app_lock_enabled: bool,
    /// Inactivity timeout in seconds before re-locking (0 = immediate on background).
    pub app_lock_timeout_secs: u64,
    pub hide_notification_previews: bool,
    /// 0 = generic ("New encrypted message"), 1 = sender name only, 2 = full preview
    pub notification_preview_mode: u8,
    pub notifications_enabled: bool,
    /// Default disappearing message lifetime in seconds for new chats (0 = off).
    pub default_disappearing_secs: u64,
    pub screenshot_protection: bool,
    pub invisible_mode: bool,
    /// 0 = compact, 1 = default, 2 = large
    pub message_text_scale: u8,
    pub haptics_enabled: bool,
    pub reduced_motion: bool,
    pub last_backup_at: u64,
    pub last_backup_size: u64,
    /// 0 = Internet (default), 1 = Nearby Bluetooth
    pub transport_mode: u8,
    /// User-controlled optional fallback to Nearby BLE when recipient is reachable nearby.
    pub auto_fallback_nearby: bool,
    /// Configured WebSocket relay URL (`wss://...` or `ws://...` for self-hosted/LAN relays).
    pub relay_url: String,
}

impl Default for AppPrefs {
    fn default() -> Self {
        Self {
            theme_mode: 0,
            accent_color_argb: DEFAULT_ACCENT_COLOR_ARGB,
            app_lock_enabled: false,
            app_lock_timeout_secs: 0,
            hide_notification_previews: true,
            notification_preview_mode: 0,
            notifications_enabled: true,
            default_disappearing_secs: 0,
            screenshot_protection: false,
            invisible_mode: false,
            message_text_scale: 1,
            haptics_enabled: true,
            reduced_motion: false,
            last_backup_at: 0,
            last_backup_size: 0,
            transport_mode: TRANSPORT_MODE_INTERNET,
            auto_fallback_nearby: false,
            relay_url: String::new(),
        }
    }
}

/// Encrypted local routing metadata for our own outbound packets.
/// Allows the unified transport manager to route queued packets over the internet relay
/// without exposing recipient identifiers in plaintext SQLite columns.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct PacketRoute {
    pub recipient_ed25519: [u8; 32],
    pub routing_id: [u8; 32],
    pub relay_acked: bool,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct ReplyMeta {
    pub reply_to_id: PacketId,
    pub quote: String,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct MediaMeta {
    pub transfer_id: PacketId,
    pub kind: MediaKind,
    pub file_name: String,
    pub mime: String,
    pub total_size: u32,
    pub sha256: [u8; 32],
    pub duration_ms: u32,
    pub waveform: Vec<u8>,
    pub received_chunks: u16,
    pub total_chunks: u16,
    pub verified: bool,
}

#[derive(Serialize, Deserialize, Clone, Debug, Default, PartialEq, Eq)]
pub struct MessageMeta {
    pub edited_at: Option<u64>,
    pub deleted: bool,
    pub pinned: bool,
    /// Map of emoji -> list of reactor keys ("me" or peer ed25519 hex).
    pub reactions: BTreeMap<String, Vec<String>>,
    pub media: Option<MediaMeta>,
}

pub struct PacketMeta {
    pub id: PacketId,
    pub expires_at: u64,
    pub own: bool,
    pub size: usize,
}

pub struct Store {
    conn: Connection,
    keys: StoreKeys,
}

impl Store {
    pub fn open(path: impl AsRef<Path>, master_key: &[u8]) -> Result<Self> {
        let keys = StoreKeys::derive(master_key).map_err(|_| StoreError::WrongKey)?;
        let conn = Connection::open(path)?;
        conn.execute_batch(
            "PRAGMA journal_mode = WAL;
             PRAGMA synchronous = NORMAL;
             PRAGMA secure_delete = ON;
             PRAGMA foreign_keys = OFF;",
        )?;
        let store = Store { conn, keys };
        store.migrate()?;
        store.check_canary()?;
        Ok(store)
    }

    fn migrate(&self) -> Result<()> {
        let version: i64 = self
            .conn
            .query_row("PRAGMA user_version", [], |r| r.get(0))?;
        if version > SCHEMA_VERSION {
            return Err(StoreError::TooNew);
        }
        if version < 1 {
            // Each migration step runs in one transaction: a crash leaves the
            // previous schema intact.
            let tx = self.conn.unchecked_transaction()?;
            tx.execute_batch(
                "CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v BLOB NOT NULL);
                 CREATE TABLE IF NOT EXISTS contacts (cid BLOB PRIMARY KEY, data BLOB NOT NULL);
                 CREATE TABLE IF NOT EXISTS sessions (cid BLOB PRIMARY KEY, data BLOB NOT NULL);
                 CREATE TABLE IF NOT EXISTS messages (
                     mid BLOB PRIMARY KEY,
                     cid BLOB NOT NULL,
                     seq INTEGER NOT NULL,
                     data BLOB NOT NULL);
                 CREATE INDEX IF NOT EXISTS messages_by_contact ON messages(cid, seq);
                 CREATE TABLE IF NOT EXISTS packets (
                     pid BLOB PRIMARY KEY,
                     expires_at INTEGER NOT NULL,
                     own INTEGER NOT NULL,
                     data BLOB NOT NULL);
                 CREATE TABLE IF NOT EXISTS seen (pid BLOB PRIMARY KEY, expires_at INTEGER NOT NULL);
                 PRAGMA user_version = 1;",
            )?;
            tx.commit()?;
        }
        if version < 2 {
            let tx = self.conn.unchecked_transaction()?;
            tx.execute_batch(
                "CREATE TABLE IF NOT EXISTS attachments (
                     tid BLOB PRIMARY KEY,
                     data BLOB NOT NULL);
                 CREATE TABLE IF NOT EXISTS attachment_chunks (
                     tid BLOB NOT NULL,
                     idx INTEGER NOT NULL,
                     data BLOB NOT NULL,
                     PRIMARY KEY (tid, idx));
                 PRAGMA user_version = 2;",
            )?;
            tx.commit()?;
        }
        if version < 3 {
            let tx = self.conn.unchecked_transaction()?;
            tx.execute_batch(
                "CREATE TABLE IF NOT EXISTS packet_routes (
                     pid BLOB PRIMARY KEY,
                     data BLOB NOT NULL);
                 PRAGMA user_version = 3;",
            )?;
            tx.commit()?;
        }
        Ok(())
    }

    fn check_canary(&self) -> Result<()> {
        match self.get_meta_raw("canary")? {
            Some(v) if &v[..] == CANARY => Ok(()),
            Some(_) => Err(StoreError::WrongKey),
            None => {
                if self.has_rows()? {
                    // Data without a canary: refuse rather than mix keys.
                    return Err(StoreError::WrongKey);
                }
                self.put_meta_raw("canary", CANARY)
            }
        }
    }

    fn has_rows(&self) -> Result<bool> {
        Ok(self.conn.query_row(
            "SELECT EXISTS(SELECT 1 FROM meta) OR EXISTS(SELECT 1 FROM contacts)
                 OR EXISTS(SELECT 1 FROM messages)",
            [],
            |r| r.get(0),
        )?)
    }

    /// Runs `f` atomically: all writes inside commit together or not at all.
    pub fn atomic<T>(&self, f: impl FnOnce(&Store) -> Result<T>) -> Result<T> {
        let tx = self.conn.unchecked_transaction()?;
        let out = f(self)?;
        tx.commit()?;
        Ok(out)
    }

    fn seal<T: Serialize>(&self, aad: &[u8], value: &T) -> Vec<u8> {
        let plain = Zeroizing::new(postcard::to_allocvec(value).expect("serialise record"));
        self.keys.seal(aad, &plain)
    }

    fn unseal<T: DeserializeOwned>(&self, aad: &[u8], data: &[u8]) -> Result<T> {
        let plain = self.keys.open(aad, data).map_err(|_| StoreError::Corrupt)?;
        postcard::from_bytes(&plain).map_err(|_| StoreError::Corrupt)
    }

    pub fn contact_index(&self, ed25519: &[u8; 32]) -> [u8; 16] {
        self.keys.index(ed25519)
    }

    // ---- meta (encrypted key/value) ----

    fn get_meta_raw(&self, k: &str) -> Result<Option<Zeroizing<Vec<u8>>>> {
        let v: Option<Vec<u8>> = self
            .conn
            .query_row("SELECT v FROM meta WHERE k = ?1", [k], |r| r.get(0))
            .optional()?;
        match v {
            None => Ok(None),
            Some(v) => {
                let aad = [b"meta:".as_slice(), k.as_bytes()].concat();
                match self.keys.open(&aad, &v) {
                    Ok(p) => Ok(Some(p)),
                    Err(_) if k == "canary" => Err(StoreError::WrongKey),
                    Err(_) => Err(StoreError::Corrupt),
                }
            }
        }
    }

    fn put_meta_raw(&self, k: &str, v: &[u8]) -> Result<()> {
        let aad = [b"meta:".as_slice(), k.as_bytes()].concat();
        self.conn.execute(
            "INSERT OR REPLACE INTO meta (k, v) VALUES (?1, ?2)",
            params![k, self.keys.seal(&aad, v)],
        )?;
        Ok(())
    }

    pub fn get_secret(&self, k: &str) -> Result<Option<Zeroizing<Vec<u8>>>> {
        self.get_meta_raw(k)
    }

    pub fn put_secret(&self, k: &str, v: &[u8]) -> Result<()> {
        self.put_meta_raw(k, v)
    }

    pub fn get_meta<T: DeserializeOwned>(&self, k: &str) -> Result<Option<T>> {
        match self.get_meta_raw(k)? {
            None => Ok(None),
            Some(p) => postcard::from_bytes(&p)
                .map(Some)
                .map_err(|_| StoreError::Corrupt),
        }
    }

    pub fn put_meta<T: Serialize>(&self, k: &str, v: &T) -> Result<()> {
        let plain = Zeroizing::new(postcard::to_allocvec(v).expect("serialise meta"));
        self.put_meta_raw(k, &plain)
    }

    // ---- contacts ----

    pub fn put_contact(&self, c: &Contact) -> Result<()> {
        let cid = self.contact_index(&c.bundle.ed25519);
        let aad = [b"contact:".as_slice(), &cid].concat();
        self.conn.execute(
            "INSERT OR REPLACE INTO contacts (cid, data) VALUES (?1, ?2)",
            params![cid.as_slice(), self.seal(&aad, c)],
        )?;
        Ok(())
    }

    pub fn contacts(&self) -> Result<Vec<Contact>> {
        let mut stmt = self.conn.prepare("SELECT cid, data FROM contacts")?;
        let rows = stmt.query_map([], |r| {
            Ok((r.get::<_, Vec<u8>>(0)?, r.get::<_, Vec<u8>>(1)?))
        })?;
        let mut out = Vec::new();
        for row in rows {
            let (cid, data) = row?;
            let aad = [b"contact:".as_slice(), &cid].concat();
            let c: Contact = self.unseal(&aad, &data)?;
            if self.contact_index(&c.bundle.ed25519)[..] != cid[..] {
                return Err(StoreError::Corrupt);
            }
            out.push(c);
        }
        Ok(out)
    }

    pub fn delete_contact(&self, ed25519: &[u8; 32]) -> Result<()> {
        let cid = self.contact_index(ed25519);
        self.conn
            .execute("DELETE FROM contacts WHERE cid = ?1", [cid.as_slice()])?;
        self.conn
            .execute("DELETE FROM sessions WHERE cid = ?1", [cid.as_slice()])?;
        self.conn
            .execute("DELETE FROM messages WHERE cid = ?1", [cid.as_slice()])?;
        let mut prefs = self.contact_prefs_map()?;
        if prefs.remove(ed25519).is_some() {
            self.put_meta("contact_prefs_v1", &prefs)?;
        }
        Ok(())
    }

    // ---- encrypted per-contact & app preferences ----

    pub fn contact_prefs_map(&self) -> Result<BTreeMap<[u8; 32], ContactPrefs>> {
        Ok(self.get_meta("contact_prefs_v1")?.unwrap_or_default())
    }

    pub fn contact_prefs(&self, ed25519: &[u8; 32]) -> Result<ContactPrefs> {
        Ok(self
            .contact_prefs_map()?
            .remove(ed25519)
            .unwrap_or_default())
    }

    pub fn set_contact_prefs(&self, ed25519: &[u8; 32], prefs: ContactPrefs) -> Result<()> {
        let mut map = self.contact_prefs_map()?;
        map.insert(*ed25519, prefs);
        self.put_meta("contact_prefs_v1", &map)
    }

    pub fn app_prefs(&self) -> Result<AppPrefs> {
        if let Some(v3) = self.get_meta::<AppPrefs>("app_prefs_v3")? {
            return Ok(v3);
        }
        if let Some(v2) = self.get_meta::<AppPrefsV2>("app_prefs_v2")? {
            return Ok(AppPrefs {
                theme_mode: v2.theme_mode,
                accent_color_argb: v2.accent_color_argb,
                app_lock_enabled: v2.app_lock_enabled,
                app_lock_timeout_secs: v2.app_lock_timeout_secs,
                hide_notification_previews: v2.hide_notification_previews,
                notification_preview_mode: v2.notification_preview_mode,
                notifications_enabled: v2.notifications_enabled,
                default_disappearing_secs: v2.default_disappearing_secs,
                screenshot_protection: v2.screenshot_protection,
                invisible_mode: v2.invisible_mode,
                message_text_scale: v2.message_text_scale,
                haptics_enabled: v2.haptics_enabled,
                reduced_motion: v2.reduced_motion,
                last_backup_at: v2.last_backup_at,
                last_backup_size: v2.last_backup_size,
                ..AppPrefs::default()
            });
        }
        if let Some(v1) = self.get_meta::<AppPrefsV1>("app_prefs_v1")? {
            return Ok(AppPrefs {
                theme_mode: v1.theme_mode,
                app_lock_enabled: v1.app_lock_enabled,
                hide_notification_previews: v1.hide_notification_previews,
                notification_preview_mode: if v1.hide_notification_previews { 0 } else { 2 },
                notifications_enabled: v1.notifications_enabled,
                default_disappearing_secs: v1.default_disappearing_secs,
                ..AppPrefs::default()
            });
        }
        Ok(AppPrefs::default())
    }

    pub fn set_app_prefs(&self, prefs: &AppPrefs) -> Result<()> {
        self.put_meta("app_prefs_v3", prefs)
    }

    // ---- encrypted message extensions (edits, reactions, pins, media) ----

    pub fn msg_meta_map(&self) -> Result<BTreeMap<PacketId, MessageMeta>> {
        Ok(self.get_meta("msg_meta_v1")?.unwrap_or_default())
    }

    pub fn msg_meta(&self, msg_id: &PacketId) -> Result<Option<MessageMeta>> {
        Ok(self.msg_meta_map()?.remove(msg_id))
    }

    pub fn put_msg_meta(&self, msg_id: &PacketId, meta: MessageMeta) -> Result<()> {
        let mut map = self.msg_meta_map()?;
        map.insert(*msg_id, meta);
        self.put_meta("msg_meta_v1", &map)
    }

    pub fn delete_msg_meta(&self, msg_id: &PacketId) -> Result<()> {
        let mut map = self.msg_meta_map()?;
        if let Some(removed) = map.remove(msg_id) {
            self.put_meta("msg_meta_v1", &map)?;
            if let Some(media) = removed.media {
                let _ = self.delete_attachment(&media.transfer_id);
            }
        }
        Ok(())
    }

    // ---- encrypted local recent search history ----

    pub fn recent_searches(&self) -> Result<Vec<String>> {
        Ok(self.get_meta("recent_searches_v1")?.unwrap_or_default())
    }

    pub fn add_recent_search(&self, query: &str) -> Result<()> {
        let clean = query.trim();
        if clean.is_empty() {
            return Ok(());
        }
        let mut list = self.recent_searches()?;
        list.retain(|q| !q.eq_ignore_ascii_case(clean));
        list.insert(0, clean.chars().take(64).collect());
        list.truncate(10);
        self.put_meta("recent_searches_v1", &list)
    }

    pub fn clear_recent_searches(&self) -> Result<()> {
        let empty: Vec<String> = Vec::new();
        self.put_meta("recent_searches_v1", &empty)
    }

    // ---- encrypted attachments & resumable chunks ----

    fn attachment_aad(tid: &[u8]) -> Vec<u8> {
        [b"attachment:".as_slice(), tid].concat()
    }

    fn chunk_aad(tid: &[u8], idx: u16) -> Vec<u8> {
        let mut aad = Vec::with_capacity(14 + tid.len());
        aad.extend_from_slice(b"att_chunk:");
        aad.extend_from_slice(tid);
        aad.extend_from_slice(&idx.to_be_bytes());
        aad
    }

    pub fn put_attachment_chunk(&self, tid: &PacketId, idx: u16, data: &[u8]) -> Result<()> {
        let aad = Self::chunk_aad(tid, idx);
        self.conn.execute(
            "INSERT OR REPLACE INTO attachment_chunks (tid, idx, data) VALUES (?1, ?2, ?3)",
            params![tid.as_slice(), i64::from(idx), self.keys.seal(&aad, data)],
        )?;
        Ok(())
    }

    pub fn attachment_chunk_count(&self, tid: &PacketId) -> Result<u16> {
        let count: i64 = self.conn.query_row(
            "SELECT COUNT(*) FROM attachment_chunks WHERE tid = ?1",
            [tid.as_slice()],
            |r| r.get(0),
        )?;
        Ok(count.clamp(0, i64::from(u16::MAX)) as u16)
    }

    pub fn reassemble_attachment(
        &self,
        tid: &PacketId,
        total_chunks: u16,
    ) -> Result<Option<Zeroizing<Vec<u8>>>> {
        let mut stmt = self
            .conn
            .prepare("SELECT idx, data FROM attachment_chunks WHERE tid = ?1 ORDER BY idx ASC")?;
        let rows = stmt.query_map([tid.as_slice()], |r| {
            Ok((r.get::<_, i64>(0)?, r.get::<_, Vec<u8>>(1)?))
        })?;
        let mut out = Zeroizing::new(Vec::new());
        let mut expected = 0u16;
        for row in rows {
            let (idx_i, enc) = row?;
            if idx_i != i64::from(expected) {
                return Ok(None);
            }
            let aad = Self::chunk_aad(tid, expected);
            let plain = self
                .keys
                .open(&aad, &enc)
                .map_err(|_| StoreError::Corrupt)?;
            out.extend_from_slice(&plain);
            expected = expected.saturating_add(1);
        }
        if expected != total_chunks {
            return Ok(None);
        }
        Ok(Some(out))
    }

    pub fn clear_attachment_chunks(&self, tid: &PacketId) -> Result<()> {
        self.conn.execute(
            "DELETE FROM attachment_chunks WHERE tid = ?1",
            [tid.as_slice()],
        )?;
        Ok(())
    }

    pub fn put_attachment(&self, tid: &PacketId, data: &[u8]) -> Result<()> {
        let aad = Self::attachment_aad(tid);
        self.conn.execute(
            "INSERT OR REPLACE INTO attachments (tid, data) VALUES (?1, ?2)",
            params![tid.as_slice(), self.keys.seal(&aad, data)],
        )?;
        self.clear_attachment_chunks(tid)?;
        Ok(())
    }

    pub fn attachment(&self, tid: &PacketId) -> Result<Option<Zeroizing<Vec<u8>>>> {
        let data: Option<Vec<u8>> = self
            .conn
            .query_row(
                "SELECT data FROM attachments WHERE tid = ?1",
                [tid.as_slice()],
                |r| r.get(0),
            )
            .optional()?;
        let aad = Self::attachment_aad(tid);
        data.map(|d| self.keys.open(&aad, &d).map_err(|_| StoreError::Corrupt))
            .transpose()
    }

    pub fn delete_attachment(&self, tid: &PacketId) -> Result<()> {
        self.conn
            .execute("DELETE FROM attachments WHERE tid = ?1", [tid.as_slice()])?;
        self.clear_attachment_chunks(tid)?;
        Ok(())
    }

    pub fn clear_all_attachments(&self) -> Result<u64> {
        let bytes: i64 = self.conn.query_row(
            "SELECT IFNULL(SUM(length(data)), 0) FROM attachments",
            [],
            |r| r.get(0),
        )?;
        self.conn
            .execute_batch("DELETE FROM attachments; DELETE FROM attachment_chunks;")?;
        Ok(bytes.max(0) as u64)
    }

    // ---- real telemetry helpers ----

    pub fn db_size_bytes(&self) -> u64 {
        let page_count: i64 = self
            .conn
            .query_row("PRAGMA page_count", [], |r| r.get(0))
            .unwrap_or(0);
        let page_size: i64 = self
            .conn
            .query_row("PRAGMA page_size", [], |r| r.get(0))
            .unwrap_or(4096);
        (page_count.max(0) as u64).saturating_mul(page_size.max(0) as u64)
    }

    pub fn attachment_storage_bytes(&self) -> u64 {
        let a: i64 = self
            .conn
            .query_row(
                "SELECT IFNULL(SUM(length(data)), 0) FROM attachments",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let c: i64 = self
            .conn
            .query_row(
                "SELECT IFNULL(SUM(length(data)), 0) FROM attachment_chunks",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        (a.max(0) as u64).saturating_add(c.max(0) as u64)
    }

    pub fn session_count(&self) -> u32 {
        let n: i64 = self
            .conn
            .query_row("SELECT COUNT(*) FROM sessions", [], |r| r.get(0))
            .unwrap_or(0);
        n.clamp(0, i64::from(u32::MAX)) as u32
    }

    pub fn message_count(&self) -> u32 {
        let n: i64 = self
            .conn
            .query_row("SELECT COUNT(*) FROM messages", [], |r| r.get(0))
            .unwrap_or(0);
        n.clamp(0, i64::from(u32::MAX)) as u32
    }

    pub fn packet_counts(&self, now: u64) -> (u32, u32) {
        let own: i64 = self
            .conn
            .query_row(
                "SELECT COUNT(*) FROM packets WHERE own = 1 AND expires_at > ?1",
                [now as i64],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let relay: i64 = self
            .conn
            .query_row(
                "SELECT COUNT(*) FROM packets WHERE own = 0 AND expires_at > ?1",
                [now as i64],
                |r| r.get(0),
            )
            .unwrap_or(0);
        (
            own.clamp(0, i64::from(u32::MAX)) as u32,
            relay.clamp(0, i64::from(u32::MAX)) as u32,
        )
    }

    // ---- encrypted message reply metadata ----

    pub fn reply_meta_map(&self) -> Result<BTreeMap<PacketId, ReplyMeta>> {
        Ok(self.get_meta("msg_replies_v1")?.unwrap_or_default())
    }

    pub fn put_reply_meta(&self, msg_id: &PacketId, meta: ReplyMeta) -> Result<()> {
        let mut map = self.reply_meta_map()?;
        map.insert(*msg_id, meta);
        self.put_meta("msg_replies_v1", &map)
    }

    pub fn delete_reply_meta(&self, msg_id: &PacketId) -> Result<()> {
        let mut map = self.reply_meta_map()?;
        if map.remove(msg_id).is_some() {
            self.put_meta("msg_replies_v1", &map)?;
        }
        Ok(())
    }

    // ---- Olm sessions (serialised pickles, most recently used first) ----

    pub fn put_sessions(&self, ed25519: &[u8; 32], pickles: &[u8]) -> Result<()> {
        let cid = self.contact_index(ed25519);
        let aad = [b"sessions:".as_slice(), &cid].concat();
        self.conn.execute(
            "INSERT OR REPLACE INTO sessions (cid, data) VALUES (?1, ?2)",
            params![cid.as_slice(), self.keys.seal(&aad, pickles)],
        )?;
        Ok(())
    }

    pub fn sessions(&self, ed25519: &[u8; 32]) -> Result<Option<Zeroizing<Vec<u8>>>> {
        let cid = self.contact_index(ed25519);
        let data: Option<Vec<u8>> = self
            .conn
            .query_row(
                "SELECT data FROM sessions WHERE cid = ?1",
                [cid.as_slice()],
                |r| r.get(0),
            )
            .optional()?;
        let aad = [b"sessions:".as_slice(), &cid].concat();
        data.map(|d| self.keys.open(&aad, &d).map_err(|_| StoreError::Corrupt))
            .transpose()
    }

    pub fn clear_all_sessions(&self) -> Result<()> {
        self.conn.execute("DELETE FROM sessions", [])?;
        Ok(())
    }

    // ---- messages ----

    fn message_aad(mid: &[u8], cid: &[u8]) -> Vec<u8> {
        [b"message:".as_slice(), mid, cid].concat()
    }

    /// Inserts a message; returns false if a message with this id already exists.
    pub fn insert_message(&self, m: &StoredMessage) -> Result<bool> {
        let cid = self.contact_index(&m.contact);
        let n = self.conn.execute(
            "INSERT OR IGNORE INTO messages (mid, cid, seq, data)
             VALUES (?1, ?2, (SELECT IFNULL(MAX(seq), 0) + 1 FROM messages), ?3)",
            params![
                m.id.as_slice(),
                cid.as_slice(),
                self.seal(&Self::message_aad(&m.id, &cid), m)
            ],
        )?;
        Ok(n == 1)
    }

    pub fn update_message(&self, m: &StoredMessage) -> Result<()> {
        let cid = self.contact_index(&m.contact);
        self.conn.execute(
            "UPDATE messages SET data = ?3 WHERE mid = ?1 AND cid = ?2",
            params![
                m.id.as_slice(),
                cid.as_slice(),
                self.seal(&Self::message_aad(&m.id, &cid), m)
            ],
        )?;
        Ok(())
    }

    pub fn message(&self, id: &PacketId) -> Result<Option<StoredMessage>> {
        let row: Option<(Vec<u8>, Vec<u8>)> = self
            .conn
            .query_row(
                "SELECT cid, data FROM messages WHERE mid = ?1",
                [id.as_slice()],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()?;
        row.map(|(cid, data)| self.unseal(&Self::message_aad(id, &cid), &data))
            .transpose()
    }

    /// The newest `limit` messages of a conversation, oldest first.
    pub fn messages(&self, ed25519: &[u8; 32], limit: u32) -> Result<Vec<StoredMessage>> {
        let cid = self.contact_index(ed25519);
        let mut stmt = self
            .conn
            .prepare("SELECT mid, data FROM messages WHERE cid = ?1 ORDER BY seq DESC LIMIT ?2")?;
        let rows = stmt.query_map(params![cid.as_slice(), limit], |r| {
            Ok((r.get::<_, Vec<u8>>(0)?, r.get::<_, Vec<u8>>(1)?))
        })?;
        let mut out = Vec::new();
        for row in rows {
            let (mid, data) = row?;
            out.push(self.unseal::<StoredMessage>(&Self::message_aad(&mid, &cid), &data)?);
        }
        out.reverse();
        Ok(out)
    }

    pub fn all_messages(&self) -> Result<Vec<StoredMessage>> {
        let mut stmt = self
            .conn
            .prepare("SELECT mid, cid, data FROM messages ORDER BY seq ASC")?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, Vec<u8>>(0)?,
                r.get::<_, Vec<u8>>(1)?,
                r.get::<_, Vec<u8>>(2)?,
            ))
        })?;
        let mut out = Vec::new();
        for row in rows {
            let (mid, cid, data) = row?;
            out.push(self.unseal::<StoredMessage>(&Self::message_aad(&mid, &cid), &data)?);
        }
        Ok(out)
    }

    pub fn delete_message(&self, id: &PacketId) -> Result<()> {
        self.conn
            .execute("DELETE FROM messages WHERE mid = ?1", [id.as_slice()])?;
        self.conn.execute(
            "DELETE FROM packets WHERE pid = ?1 AND own = 1",
            [id.as_slice()],
        )?;
        self.conn
            .execute("DELETE FROM packet_routes WHERE pid = ?1", [id.as_slice()])?;
        self.delete_reply_meta(id)?;
        self.delete_msg_meta(id)?;
        Ok(())
    }

    pub fn delete_messages(&self, ed25519: &[u8; 32]) -> Result<()> {
        let cid = self.contact_index(ed25519);
        let existing = self.messages(ed25519, 500)?;
        self.conn
            .execute("DELETE FROM messages WHERE cid = ?1", [cid.as_slice()])?;
        if !existing.is_empty() {
            let mut map = self.reply_meta_map()?;
            let mut changed = false;
            for m in &existing {
                if map.remove(&m.id).is_some() {
                    changed = true;
                }
            }
            if changed {
                self.put_meta("msg_replies_v1", &map)?;
            }
            let mut meta_map = self.msg_meta_map()?;
            let mut meta_changed = false;
            for m in &existing {
                if let Some(removed) = meta_map.remove(&m.id) {
                    meta_changed = true;
                    if let Some(media) = removed.media {
                        let _ = self.delete_attachment(&media.transfer_id);
                    }
                }
            }
            if meta_changed {
                self.put_meta("msg_meta_v1", &meta_map)?;
            }
        }
        Ok(())
    }

    /// Removes messages whose conversation disappearing-message timer has elapsed.
    /// Returns true if any message was deleted.
    pub fn prune_disappearing_messages(&self, now: u64) -> Result<bool> {
        let prefs_map = self.contact_prefs_map()?;
        let mut deleted_any = false;
        for (ed25519, prefs) in prefs_map {
            if prefs.disappearing_secs == 0 {
                continue;
            }
            let msgs = self.messages(&ed25519, 500)?;
            for m in msgs {
                let base_time = m.received_at.max(m.sent_at);
                if now >= base_time.saturating_add(prefs.disappearing_secs) {
                    self.delete_message(&m.id)?;
                    deleted_any = true;
                }
            }
        }
        Ok(deleted_any)
    }

    // ---- store-and-forward packets (already end-to-end encrypted) ----

    pub fn put_packet(&self, id: &PacketId, expires_at: u64, own: bool, data: &[u8]) -> Result<()> {
        let aad = [b"packet:".as_slice(), id].concat();
        self.conn.execute(
            "INSERT OR REPLACE INTO packets (pid, expires_at, own, data) VALUES (?1, ?2, ?3, ?4)",
            params![
                id.as_slice(),
                expires_at as i64,
                own,
                self.keys.seal(&aad, data)
            ],
        )?;
        Ok(())
    }

    pub fn packet(&self, id: &PacketId) -> Result<Option<Zeroizing<Vec<u8>>>> {
        let data: Option<Vec<u8>> = self
            .conn
            .query_row(
                "SELECT data FROM packets WHERE pid = ?1",
                [id.as_slice()],
                |r| r.get(0),
            )
            .optional()?;
        let aad = [b"packet:".as_slice(), id].concat();
        data.map(|d| self.keys.open(&aad, &d).map_err(|_| StoreError::Corrupt))
            .transpose()
    }

    pub fn delete_packet(&self, id: &PacketId) -> Result<()> {
        self.conn
            .execute("DELETE FROM packets WHERE pid = ?1", [id.as_slice()])?;
        self.conn
            .execute("DELETE FROM packet_routes WHERE pid = ?1", [id.as_slice()])?;
        Ok(())
    }

    // ---- encrypted packet routing metadata (for unified internet + BLE delivery) ----

    pub fn put_packet_route(&self, id: &PacketId, route: &PacketRoute) -> Result<()> {
        let aad = [b"packet_route:".as_slice(), id].concat();
        self.conn.execute(
            "INSERT OR REPLACE INTO packet_routes (pid, data) VALUES (?1, ?2)",
            params![id.as_slice(), self.seal(&aad, route)],
        )?;
        Ok(())
    }

    pub fn packet_route(&self, id: &PacketId) -> Result<Option<PacketRoute>> {
        let data: Option<Vec<u8>> = self
            .conn
            .query_row(
                "SELECT data FROM packet_routes WHERE pid = ?1",
                [id.as_slice()],
                |r| r.get(0),
            )
            .optional()?;
        let aad = [b"packet_route:".as_slice(), id].concat();
        data.map(|d| self.unseal(&aad, &d)).transpose()
    }

    pub fn mark_packet_relay_acked(&self, id: &PacketId) -> Result<bool> {
        if let Some(mut route) = self.packet_route(id)? {
            if !route.relay_acked {
                route.relay_acked = true;
                self.put_packet_route(id, &route)?;
                return Ok(true);
            }
        }
        Ok(false)
    }

    /// Returns own unexpired packets that have a routing destination and have not yet
    /// been acknowledged by the internet relay.
    pub fn pending_internet_packets(&self, now: u64) -> Result<Vec<(PacketId, PacketRoute, Vec<u8>)>> {
        let mut stmt = self.conn.prepare(
            "SELECT p.pid, r.data, p.data
             FROM packets p
             INNER JOIN packet_routes r ON p.pid = r.pid
             WHERE p.own = 1 AND p.expires_at > ?1
             ORDER BY p.expires_at ASC",
        )?;
        let rows = stmt.query_map([now as i64], |r| {
            Ok((
                r.get::<_, Vec<u8>>(0)?,
                r.get::<_, Vec<u8>>(1)?,
                r.get::<_, Vec<u8>>(2)?,
            ))
        })?;
        let mut out = Vec::new();
        for row in rows {
            let (pid_vec, route_ct, pkt_ct) = row?;
            let id: PacketId = pid_vec
                .as_slice()
                .try_into()
                .map_err(|_| StoreError::Corrupt)?;
            let route_aad = [b"packet_route:".as_slice(), &id].concat();
            let route: PacketRoute = self.unseal(&route_aad, &route_ct)?;
            if route.relay_acked {
                continue;
            }
            let pkt_aad = [b"packet:".as_slice(), &id].concat();
            let pkt_raw = self
                .keys
                .open(&pkt_aad, &pkt_ct)
                .map_err(|_| StoreError::Corrupt)?;
            out.push((id, route, pkt_raw.to_vec()));
        }
        Ok(out)
    }

    pub fn packet_index(&self) -> Result<Vec<PacketMeta>> {
        let mut stmt = self
            .conn
            .prepare("SELECT pid, expires_at, own, length(data) FROM packets")?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, Vec<u8>>(0)?,
                r.get::<_, i64>(1)?,
                r.get::<_, bool>(2)?,
                r.get::<_, i64>(3)?,
            ))
        })?;
        let mut out = Vec::new();
        for row in rows {
            let (pid, exp, own, size) = row?;
            let id: PacketId = pid.as_slice().try_into().map_err(|_| StoreError::Corrupt)?;
            out.push(PacketMeta {
                id,
                expires_at: exp.max(0) as u64,
                own,
                size: size.max(0) as usize,
            });
        }
        Ok(out)
    }

    // ---- seen packet ids (duplicate / replay suppression) ----

    /// Records a packet id. Returns false if it was already known.
    pub fn mark_seen(&self, id: &PacketId, expires_at: u64) -> Result<bool> {
        let n = self.conn.execute(
            "INSERT OR IGNORE INTO seen (pid, expires_at) VALUES (?1, ?2)",
            params![id.as_slice(), expires_at as i64],
        )?;
        Ok(n == 1)
    }

    pub fn is_seen(&self, id: &PacketId) -> Result<bool> {
        Ok(self.conn.query_row(
            "SELECT EXISTS(SELECT 1 FROM seen WHERE pid = ?1)",
            [id.as_slice()],
            |r| r.get(0),
        )?)
    }

    /// Removes expired seen-ids and packets. Returns ids of own packets that expired.
    pub fn prune(&self, seen_before: u64, now: u64) -> Result<Vec<PacketId>> {
        self.conn.execute(
            "DELETE FROM seen WHERE expires_at < ?1",
            [seen_before as i64],
        )?;
        let mut stmt = self
            .conn
            .prepare("SELECT pid FROM packets WHERE own = 1 AND expires_at <= ?1")?;
        let expired_own = stmt
            .query_map([now as i64], |r| r.get::<_, Vec<u8>>(0))?
            .filter_map(|r| r.ok())
            .filter_map(|v| PacketId::try_from(v.as_slice()).ok())
            .collect();
        self.conn
            .execute("DELETE FROM packets WHERE expires_at <= ?1", [now as i64])?;
        self.conn.execute(
            "DELETE FROM packet_routes WHERE pid NOT IN (SELECT pid FROM packets)",
            [],
        )?;
        Ok(expired_own)
    }

    /// Deletes every row and compacts the file so freed pages are overwritten.
    pub fn wipe(&self) -> Result<()> {
        self.conn.execute_batch(
            "DELETE FROM meta; DELETE FROM contacts; DELETE FROM sessions;
             DELETE FROM messages; DELETE FROM packets; DELETE FROM packet_routes;
             DELETE FROM seen; DELETE FROM attachments; DELETE FROM attachment_chunks;",
        )?;
        self.conn.execute_batch("VACUUM;")?;
        self.conn
            .query_row("PRAGMA wal_checkpoint(TRUNCATE)", [], |_| Ok(()))?;
        self.put_meta_raw("canary", CANARY)
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::identity::Identity;

    pub fn temp_db() -> std::path::PathBuf {
        let name = format!(
            "miso-test-{}.db",
            crate::crypto::random_bytes::<8>()
                .iter()
                .map(|b| format!("{b:02x}"))
                .collect::<String>()
        );
        std::env::temp_dir().join(name)
    }

    fn contact() -> Contact {
        Contact {
            bundle: Identity::generate(1).bundle(),
            nickname: "Bo".into(),
            verified: false,
            blocked: false,
            added_at: 1,
            unread: 0,
            last_activity: 1,
        }
    }

    #[test]
    fn data_persists_across_reopen_and_is_encrypted_on_disk() {
        let path = temp_db();
        let key = [7u8; 32];
        let c = contact();
        let msg = StoredMessage {
            id: [1; 16],
            contact: c.bundle.ed25519,
            outgoing: true,
            text: "very secret text".into(),
            sent_at: 10,
            received_at: 10,
            expires_at: 100,
            status: Status::Pending,
        };
        {
            let s = Store::open(&path, &key).unwrap();
            s.put_contact(&c).unwrap();
            assert!(s.insert_message(&msg).unwrap());
            assert!(!s.insert_message(&msg).unwrap(), "duplicate id rejected");
            s.put_secret("identity", b"private key material").unwrap();
        }
        let s = Store::open(&path, &key).unwrap();
        assert_eq!(s.contacts().unwrap(), vec![c.clone()]);
        assert_eq!(s.messages(&c.bundle.ed25519, 10).unwrap(), vec![msg]);
        assert_eq!(
            &**s.get_secret("identity").unwrap().unwrap(),
            b"private key material"
        );
        drop(s);

        // Nothing sensitive is visible in the raw file (or its WAL).
        let mut raw = std::fs::read(&path).unwrap();
        if let Ok(wal) = std::fs::read(path.with_extension("db-wal")) {
            raw.extend(wal);
        }
        let contains = |needle: &[u8]| raw.windows(needle.len()).any(|w| w == needle);
        assert!(!contains(b"very secret text"));
        assert!(!contains(b"private key material"));
        assert!(!contains(&c.bundle.ed25519));
        assert!(!contains(b"Bo\x00"));
    }

    #[test]
    fn wrong_key_is_rejected() {
        let path = temp_db();
        Store::open(&path, &[1u8; 32]).unwrap();
        assert!(matches!(
            Store::open(&path, &[2u8; 32]),
            Err(StoreError::WrongKey)
        ));
        assert!(Store::open(&path, &[1u8; 32]).is_ok());
    }

    #[test]
    fn swapped_rows_fail_authentication() {
        let path = temp_db();
        let s = Store::open(&path, &[3u8; 32]).unwrap();
        s.put_secret("a", b"one").unwrap();
        s.put_secret("b", b"two").unwrap();
        s.conn
            .execute(
                "UPDATE meta SET v = (SELECT v FROM meta WHERE k = 'a') WHERE k = 'b'",
                [],
            )
            .unwrap();
        assert!(matches!(s.get_secret("b"), Err(StoreError::Corrupt)));
    }

    #[test]
    fn seen_ids_and_packet_expiry() {
        let s = Store::open(temp_db(), &[4u8; 32]).unwrap();
        assert!(s.mark_seen(&[1; 16], 100).unwrap());
        assert!(!s.mark_seen(&[1; 16], 100).unwrap());
        s.put_packet(&[2; 16], 50, true, b"p").unwrap();
        s.put_packet(&[3; 16], 500, false, b"q").unwrap();
        let expired = s.prune(101, 60).unwrap();
        assert_eq!(expired, vec![[2u8; 16]]);
        assert!(!s.is_seen(&[1; 16]).unwrap());
        assert!(s.packet(&[2; 16]).unwrap().is_none());
        assert_eq!(&**s.packet(&[3; 16]).unwrap().unwrap(), b"q");
    }

    #[test]
    fn atomic_rolls_back_on_error() {
        let s = Store::open(temp_db(), &[5u8; 32]).unwrap();
        let r: Result<()> = s.atomic(|s| {
            s.put_secret("x", b"1")?;
            Err(StoreError::Corrupt)
        });
        assert!(r.is_err());
        assert!(s.get_secret("x").unwrap().is_none());
    }

    #[test]
    fn wipe_removes_everything() {
        let path = temp_db();
        let s = Store::open(&path, &[6u8; 32]).unwrap();
        let c = contact();
        s.put_contact(&c).unwrap();
        s.put_secret("identity", b"k").unwrap();
        s.wipe().unwrap();
        assert!(s.contacts().unwrap().is_empty());
        assert!(s.get_secret("identity").unwrap().is_none());
        drop(s);
        assert!(Store::open(&path, &[6u8; 32]).is_ok());
    }
}
