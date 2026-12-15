//! MISO Rust core library and UniFFI interface.
//!
//! All cryptography, identity management, end-to-end messaging, mesh routing,
//! duplicate/replay detection, encrypted local persistence, and encrypted
//! backup/restoration live here. The Android layer only supplies hardware BLE
//! I/O, Android Keystore master-key wrapping, permissions, and UI rendering.

pub mod backup;
pub mod bluetooth;
pub mod crypto;
pub mod identity;
pub mod internet;
pub mod mesh;
pub mod messages;
pub mod protocol;
pub mod storage;
pub mod transport;

use std::sync::{Arc, Mutex};

use crate::backup::BackupError;
use crate::identity::Identity;
use crate::internet::InternetStatus;
use crate::messages::MessageError;
use crate::protocol::{sanitize_nickname, sanitize_relay_url, MediaKind, PacketId};
use crate::storage::{
    AppPrefs, Contact, ContactPrefs, MediaMeta, MessageMeta, ReplyMeta, Status, Store, StoreError,
    StoredMessage, DEFAULT_ACCENT_COLOR_ARGB,
};
use crate::transport::{TransportAction, TransportManager, TransportMode};

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum MisoError {
    #[error("storage error: {detail}")]
    Storage { detail: String },
    #[error("no local identity exists yet")]
    NoIdentity,
    #[error("invalid identifier or invitation code")]
    InvalidInput,
    #[error("unknown contact")]
    UnknownContact,
    #[error("contact is blocked")]
    ContactBlocked,
    #[error("message is empty or exceeds size limit")]
    InvalidMessage,
    #[error("cryptographic operation failed")]
    Crypto,
    #[error("{detail}")]
    Backup { detail: String },
}

impl From<StoreError> for MisoError {
    fn from(e: StoreError) -> Self {
        MisoError::Storage {
            detail: e.to_string(),
        }
    }
}

impl From<MessageError> for MisoError {
    fn from(e: MessageError) -> Self {
        match e {
            MessageError::Store(s) => s.into(),
            MessageError::UnknownContact => MisoError::UnknownContact,
            MessageError::ContactBlocked => MisoError::ContactBlocked,
            MessageError::InvalidText => MisoError::InvalidMessage,
            MessageError::InvalidBundle => MisoError::InvalidInput,
            MessageError::Crypto(_) | MessageError::Session => MisoError::Crypto,
        }
    }
}

impl From<BackupError> for MisoError {
    fn from(e: BackupError) -> Self {
        MisoError::Backup {
            detail: e.to_string(),
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LocalIdentityInfo {
    pub id_hex: String,
    pub routing_id_hex: String,
    pub nickname: String,
    pub fingerprint: String,
    pub invite_code: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ContactInfo {
    pub id_hex: String,
    pub nickname: String,
    pub fingerprint: String,
    pub verified: bool,
    pub blocked: bool,
    pub pinned: bool,
    pub archived: bool,
    pub muted: bool,
    pub disappearing_secs: u64,
    pub unread: u32,
    pub last_activity: u64,
    pub last_message_preview: String,
    pub online_internet: bool,
    pub nearby_connected: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum InternetConnectionState {
    Disconnected,
    Connecting,
    Authenticating,
    Connected,
    Error,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct TransportStatusInfo {
    /// 0 = Internet (default), 1 = Nearby Bluetooth
    pub transport_mode: u8,
    pub auto_fallback_nearby: bool,
    pub relay_url: String,
    pub internet_state: InternetConnectionState,
    pub internet_error: Option<String>,
    pub internet_online_contacts: u32,
    pub ble_connected_links: u32,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct AppPreferences {
    /// 0 = System, 1 = Light, 2 = Dark
    pub theme_mode: u8,
    /// ARGB accent seed color (default Rosewood 0xFF8B5360)
    pub accent_color_argb: u32,
    pub app_lock_enabled: bool,
    pub app_lock_timeout_secs: u64,
    pub hide_notification_previews: bool,
    /// 0 = hidden/generic, 1 = sender only, 2 = full preview
    pub notification_preview_mode: u8,
    pub notifications_enabled: bool,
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
    /// Optional user-controlled automatic fallback to Nearby BLE when recipient is reachable nearby.
    pub auto_fallback_nearby: bool,
    /// Configured WebSocket relay URL (`wss://...` or `ws://...`).
    pub relay_url: String,
}

impl From<AppPrefs> for AppPreferences {
    fn from(p: AppPrefs) -> Self {
        Self {
            theme_mode: p.theme_mode,
            accent_color_argb: if p.accent_color_argb == 0 {
                DEFAULT_ACCENT_COLOR_ARGB
            } else {
                p.accent_color_argb
            },
            app_lock_enabled: p.app_lock_enabled,
            app_lock_timeout_secs: p.app_lock_timeout_secs,
            hide_notification_previews: p.hide_notification_previews,
            notification_preview_mode: p.notification_preview_mode.min(2),
            notifications_enabled: p.notifications_enabled,
            default_disappearing_secs: p.default_disappearing_secs,
            screenshot_protection: p.screenshot_protection,
            invisible_mode: p.invisible_mode,
            message_text_scale: p.message_text_scale.min(2),
            haptics_enabled: p.haptics_enabled,
            reduced_motion: p.reduced_motion,
            last_backup_at: p.last_backup_at,
            last_backup_size: p.last_backup_size,
            transport_mode: p.transport_mode.min(1),
            auto_fallback_nearby: p.auto_fallback_nearby,
            relay_url: p.relay_url,
        }
    }
}

impl From<AppPreferences> for AppPrefs {
    fn from(p: AppPreferences) -> Self {
        Self {
            theme_mode: p.theme_mode.min(2),
            accent_color_argb: if p.accent_color_argb == 0 {
                DEFAULT_ACCENT_COLOR_ARGB
            } else {
                p.accent_color_argb
            },
            app_lock_enabled: p.app_lock_enabled,
            app_lock_timeout_secs: p.app_lock_timeout_secs,
            hide_notification_previews: p.notification_preview_mode == 0,
            notification_preview_mode: p.notification_preview_mode.min(2),
            notifications_enabled: p.notifications_enabled,
            default_disappearing_secs: p.default_disappearing_secs,
            screenshot_protection: p.screenshot_protection,
            invisible_mode: p.invisible_mode,
            message_text_scale: p.message_text_scale.min(2),
            haptics_enabled: p.haptics_enabled,
            reduced_motion: p.reduced_motion,
            last_backup_at: p.last_backup_at,
            last_backup_size: p.last_backup_size,
            transport_mode: p.transport_mode.min(1),
            auto_fallback_nearby: p.auto_fallback_nearby,
            relay_url: crate::protocol::sanitize_relay_url(&p.relay_url).unwrap_or_default(),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum MediaType {
    Voice,
    Image,
    File,
}

impl From<MediaKind> for MediaType {
    fn from(k: MediaKind) -> Self {
        match k {
            MediaKind::Voice => Self::Voice,
            MediaKind::Image => Self::Image,
            MediaKind::File => Self::File,
        }
    }
}

impl From<MediaType> for MediaKind {
    fn from(t: MediaType) -> Self {
        match t {
            MediaType::Voice => Self::Voice,
            MediaType::Image => Self::Image,
            MediaType::File => Self::File,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ReactionInfo {
    pub emoji: String,
    pub count: u32,
    pub reacted_by_me: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct MediaInfo {
    pub transfer_id_hex: String,
    pub media_type: MediaType,
    pub file_name: String,
    pub mime: String,
    pub total_size: u32,
    pub duration_ms: u32,
    pub waveform: Vec<u8>,
    pub received_chunks: u16,
    pub total_chunks: u16,
    pub verified: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct SearchHit {
    pub contact_id_hex: String,
    pub contact_name: String,
    pub message_id_hex: String,
    pub text: String,
    pub timestamp: u64,
    pub outgoing: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct SecurityStatus {
    pub has_identity: bool,
    pub total_contacts: u32,
    pub verified_contacts: u32,
    pub blocked_contacts: u32,
    pub total_messages: u32,
    pub active_sessions: u32,
    pub pending_own_packets: u32,
    pub queued_relay_packets: u32,
    pub connected_links: u32,
    pub db_size_bytes: u64,
    pub attachment_bytes: u64,
    pub last_backup_at: u64,
    pub last_backup_size: u64,
    pub invisible_mode: bool,
    pub screenshot_protection: bool,
    pub app_lock_enabled: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum MessageStatus {
    Pending,
    Sent,
    Delivered,
    Failed,
    Received,
    Undecryptable,
}

impl From<Status> for MessageStatus {
    fn from(s: Status) -> Self {
        match s {
            Status::Pending => Self::Pending,
            Status::Sent => Self::Sent,
            Status::Delivered => Self::Delivered,
            Status::Failed => Self::Failed,
            Status::Received => Self::Received,
            Status::Undecryptable => Self::Undecryptable,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct MessageInfo {
    pub id_hex: String,
    pub contact_id_hex: String,
    pub outgoing: bool,
    pub text: String,
    pub sent_at: u64,
    pub received_at: u64,
    pub status: MessageStatus,
    pub reply_to_id_hex: Option<String>,
    pub reply_quote: Option<String>,
    pub edited_at: Option<u64>,
    pub deleted: bool,
    pub pinned: bool,
    pub reactions: Vec<ReactionInfo>,
    pub media: Option<MediaInfo>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct PeerInfo {
    pub link_id: u64,
    pub discovery_id_hex: String,
    pub contact_id_hex: Option<String>,
    pub nickname: String,
    pub fingerprint: String,
    pub handshake_complete: bool,
    pub is_known_contact: bool,
    pub verified: bool,
    pub blocked: bool,
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum EngineAction {
    SendChunks {
        link_id: u64,
        chunks: Vec<Vec<u8>>,
    },
    Disconnect {
        link_id: u64,
    },
    InternetSendFrame {
        frame: Vec<u8>,
    },
    InternetClose,
    MessageReceived {
        contact_id_hex: String,
        message_id_hex: String,
    },
    MessagesDelivered {
        message_ids_hex: Vec<String>,
    },
    PeersChanged,
    ConversationsChanged,
    TransportStateChanged,
}

impl From<TransportAction> for EngineAction {
    fn from(a: TransportAction) -> Self {
        match a {
            TransportAction::BleSendChunks { link_id, chunks } => {
                Self::SendChunks { link_id, chunks }
            }
            TransportAction::BleDisconnect { link_id } => Self::Disconnect { link_id },
            TransportAction::InternetSendFrame { frame } => Self::InternetSendFrame { frame },
            TransportAction::InternetClose => Self::InternetClose,
            TransportAction::MessageReceived {
                contact_ed25519,
                message_id,
            } => Self::MessageReceived {
                contact_id_hex: to_hex(&contact_ed25519),
                message_id_hex: to_hex(&message_id),
            },
            TransportAction::MessagesDelivered { ids } => Self::MessagesDelivered {
                message_ids_hex: ids.iter().map(|i| to_hex(i)).collect(),
            },
            TransportAction::PeersChanged => Self::PeersChanged,
            TransportAction::ConversationsChanged => Self::ConversationsChanged,
            TransportAction::TransportStateChanged => Self::TransportStateChanged,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct SendResult {
    pub message: MessageInfo,
    pub actions: Vec<EngineAction>,
}

struct EngineInner {
    store: Store,
    identity: Option<Identity>,
    nickname: String,
    transport: TransportManager,
}

#[derive(uniffi::Object)]
pub struct MisoEngine {
    inner: Mutex<EngineInner>,
}

#[uniffi::export]
impl MisoEngine {
    /// Opens the encrypted local database and restores any saved local identity.
    #[uniffi::constructor]
    pub fn open(
        db_path: String,
        master_key: Vec<u8>,
        now_secs: u64,
    ) -> Result<Arc<Self>, MisoError> {
        let store = Store::open(&db_path, &master_key)?;
        let identity = match store.get_secret("identity")? {
            Some(raw) => Some(Identity::from_secret_bytes(&raw).ok_or(MisoError::Crypto)?),
            None => None,
        };
        let nickname: String = store.get_meta("nickname")?.unwrap_or_default();
        let prefs = store.app_prefs().unwrap_or_default();
        let mut transport = TransportManager::new(
            now_secs,
            TransportMode::from_code(prefs.transport_mode),
            prefs.auto_fallback_nearby,
        );
        if prefs.invisible_mode {
            transport.set_discoverable(false);
        }
        Ok(Arc::new(Self {
            inner: Mutex::new(EngineInner {
                store,
                identity,
                nickname,
                transport,
            }),
        }))
    }

    pub fn has_identity(&self) -> bool {
        let g = self.inner.lock().expect("engine lock");
        g.identity.is_some()
    }

    /// Generates a new local cryptographic identity (first launch).
    pub fn create_identity(
        &self,
        nickname: String,
        now_secs: u64,
    ) -> Result<LocalIdentityInfo, MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let clean = sanitize_nickname(&nickname);
        let id = Identity::generate(now_secs);
        g.store.atomic(|s| {
            s.put_secret("identity", &id.to_secret_bytes())?;
            s.put_meta("nickname", &clean)?;
            Ok(())
        })?;
        let info = identity_info(&id, &clean);
        g.identity = Some(id);
        g.nickname = clean;
        Ok(info)
    }

    pub fn local_identity(&self) -> Result<LocalIdentityInfo, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let id = g.identity.as_ref().ok_or(MisoError::NoIdentity)?;
        Ok(identity_info(id, &g.nickname))
    }

    pub fn set_nickname(&self, nickname: String) -> Result<LocalIdentityInfo, MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let clean = sanitize_nickname(&nickname);
        g.store.put_meta("nickname", &clean)?;
        g.nickname = clean;
        let id = g.identity.as_ref().ok_or(MisoError::NoIdentity)?;
        Ok(identity_info(id, &g.nickname))
    }

    pub fn export_invite(&self) -> Result<String, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let id = g.identity.as_ref().ok_or(MisoError::NoIdentity)?;
        Ok(identity::encode_invite(&id.bundle(), &g.nickname))
    }

    /// Verifies and saves a contact from a scanned QR code or pasted invite string.
    /// Contacts added directly from an in-person QR scan start out unverified until
    /// confirmed, or can be verified immediately via safety numbers.
    pub fn accept_invite(&self, code: String, now_secs: u64) -> Result<ContactInfo, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let id = g.identity.as_ref().ok_or(MisoError::NoIdentity)?;
        let (bundle, nick) = identity::decode_invite(&code).ok_or(MisoError::InvalidInput)?;
        let contact =
            messages::upsert_contact(&g.store, &id.ed25519(), bundle, &nick, true, now_secs)?;
        Ok(contact_info(&g.store, &contact, &g.transport))
    }

    pub fn safety_number(&self, contact_id_hex: String) -> Result<String, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let id = g.identity.as_ref().ok_or(MisoError::NoIdentity)?;
        let ed = parse_key32(&contact_id_hex)?;
        let contact = g
            .store
            .contacts()?
            .into_iter()
            .find(|c| c.bundle.ed25519 == ed)
            .ok_or(MisoError::UnknownContact)?;
        Ok(id.safety_number_with(&contact.bundle))
    }

    pub fn set_contact_verified(
        &self,
        contact_id_hex: String,
        verified: bool,
    ) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let mut contact = g
            .store
            .contacts()?
            .into_iter()
            .find(|c| c.bundle.ed25519 == ed)
            .ok_or(MisoError::UnknownContact)?;
        contact.verified = verified;
        g.store.put_contact(&contact)?;
        Ok(())
    }

    pub fn set_contact_blocked(
        &self,
        contact_id_hex: String,
        blocked: bool,
    ) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let mut contact = g
            .store
            .contacts()?
            .into_iter()
            .find(|c| c.bundle.ed25519 == ed)
            .ok_or(MisoError::UnknownContact)?;
        contact.blocked = blocked;
        g.store.put_contact(&contact)?;
        Ok(())
    }

    pub fn set_contact_pinned(
        &self,
        contact_id_hex: String,
        pinned: bool,
    ) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let mut prefs = g.store.contact_prefs(&ed)?;
        prefs.pinned = pinned;
        g.store.set_contact_prefs(&ed, prefs)?;
        Ok(())
    }

    pub fn set_contact_archived(
        &self,
        contact_id_hex: String,
        archived: bool,
    ) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let mut prefs = g.store.contact_prefs(&ed)?;
        prefs.archived = archived;
        if archived {
            prefs.pinned = false;
        }
        g.store.set_contact_prefs(&ed, prefs)?;
        Ok(())
    }

    pub fn set_contact_muted(&self, contact_id_hex: String, muted: bool) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let mut prefs = g.store.contact_prefs(&ed)?;
        prefs.muted = muted;
        g.store.set_contact_prefs(&ed, prefs)?;
        Ok(())
    }

    pub fn set_contact_disappearing(
        &self,
        contact_id_hex: String,
        secs: u64,
    ) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let mut prefs = g.store.contact_prefs(&ed)?;
        prefs.disappearing_secs = secs;
        g.store.set_contact_prefs(&ed, prefs)?;
        Ok(())
    }

    /// Sets a local display nickname for a contact without altering cryptographic identity keys.
    pub fn set_contact_nickname(
        &self,
        contact_id_hex: String,
        nickname: String,
    ) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let mut contact = g
            .store
            .contacts()?
            .into_iter()
            .find(|c| c.bundle.ed25519 == ed)
            .ok_or(MisoError::UnknownContact)?;
        contact.nickname = sanitize_nickname(&nickname);
        g.store.put_contact(&contact)?;
        Ok(())
    }

    pub fn clear_conversation(&self, contact_id_hex: String) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        g.store.delete_messages(&ed)?;
        if let Some(mut c) = g
            .store
            .contacts()?
            .into_iter()
            .find(|c| c.bundle.ed25519 == ed)
        {
            c.unread = 0;
            g.store.put_contact(&c)?;
        }
        Ok(())
    }

    pub fn delete_message_local(&self, message_id_hex: String) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let mid = parse_key16(&message_id_hex)?;
        g.store.delete_message(&mid)?;
        Ok(())
    }

    pub fn app_preferences(&self) -> Result<AppPreferences, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        Ok(g.store.app_prefs()?.into())
    }

    pub fn set_app_preferences(&self, prefs: AppPreferences) -> Result<(), MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let stored: AppPrefs = prefs.into();
        g.store.set_app_prefs(&stored)?;
        g.transport
            .set_auto_fallback_nearby(stored.auto_fallback_nearby);
        let mode = TransportMode::from_code(stored.transport_mode);
        let EngineInner {
            store, transport, ..
        } = &mut *g;
        let _ = transport.set_mode(mode, store, 0);
        Ok(())
    }

    pub fn delete_contact(&self, contact_id_hex: String) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        g.store.delete_contact(&ed)?;
        Ok(())
    }

    pub fn contacts(&self) -> Result<Vec<ContactInfo>, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let prefs_map = g.store.contact_prefs_map()?;
        let list = g.store.contacts()?;
        let mut out: Vec<ContactInfo> = list
            .iter()
            .map(|c| {
                let p = prefs_map
                    .get(&c.bundle.ed25519)
                    .cloned()
                    .unwrap_or_default();
                contact_info_with_prefs(&g.store, c, &p, &g.transport)
            })
            .collect();
        out.sort_by(|a, b| {
            b.pinned
                .cmp(&a.pinned)
                .then_with(|| b.last_activity.cmp(&a.last_activity))
        });
        Ok(out)
    }

    pub fn messages(
        &self,
        contact_id_hex: String,
        limit: u32,
    ) -> Result<Vec<MessageInfo>, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let replies = g.store.reply_meta_map()?;
        let metas = g.store.msg_meta_map()?;
        let msgs = g.store.messages(&ed, limit.clamp(1, 500))?;
        Ok(msgs
            .iter()
            .map(|m| message_info_with_meta(m, replies.get(&m.id), metas.get(&m.id)))
            .collect())
    }

    pub fn mark_conversation_read(&self, contact_id_hex: String) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        if let Some(mut c) = g
            .store
            .contacts()?
            .into_iter()
            .find(|c| c.bundle.ed25519 == ed)
        {
            if c.unread > 0 {
                c.unread = 0;
                g.store.put_contact(&c)?;
            }
        }
        Ok(())
    }

    /// Encrypts, stores, and broadcasts a text message to a contact.
    pub fn send_message(
        &self,
        contact_id_hex: String,
        text: String,
        now_secs: u64,
    ) -> Result<SendResult, MisoError> {
        self.send_message_internal(contact_id_hex, text, None, now_secs)
    }

    /// Encrypts, stores, and broadcasts a reply message referencing an earlier message.
    pub fn send_reply(
        &self,
        contact_id_hex: String,
        text: String,
        reply_to_id_hex: String,
        reply_quote: String,
        now_secs: u64,
    ) -> Result<SendResult, MisoError> {
        let reply_id = parse_key16(&reply_to_id_hex)?;
        self.send_message_internal(
            contact_id_hex,
            text,
            Some((reply_id, reply_quote)),
            now_secs,
        )
    }

    /// Edits an outgoing message and sends an authenticated revision over the mesh.
    pub fn edit_message(
        &self,
        contact_id_hex: String,
        message_id_hex: String,
        new_text: String,
        now_secs: u64,
    ) -> Result<SendResult, MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let target_id = parse_key16(&message_id_hex)?;
        let EngineInner {
            store,
            identity,
            nickname,
            transport,
        } = &mut *g;
        let id = identity.as_ref().ok_or(MisoError::NoIdentity)?;
        let (updated, pkt) =
            messages::send_edit(id, store, nickname, &ed, target_id, &new_text, now_secs)?;
        let actions = transport
            .dispatch_local_packet(&pkt, store)
            .into_iter()
            .map(EngineAction::from)
            .collect();
        let reply_meta = store.reply_meta_map()?.remove(&updated.id);
        let msg_meta = store.msg_meta(&updated.id)?;
        Ok(SendResult {
            message: message_info_with_meta(&updated, reply_meta.as_ref(), msg_meta.as_ref()),
            actions,
        })
    }

    /// Deletes an outgoing message locally and sends an authenticated delete request to the peer.
    pub fn delete_message_for_everyone(
        &self,
        contact_id_hex: String,
        message_id_hex: String,
        now_secs: u64,
    ) -> Result<Vec<EngineAction>, MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let target_id = parse_key16(&message_id_hex)?;
        let EngineInner {
            store,
            identity,
            nickname,
            transport,
        } = &mut *g;
        let id = identity.as_ref().ok_or(MisoError::NoIdentity)?;
        let pkt = messages::send_delete(id, store, nickname, &ed, target_id, now_secs)?;
        Ok(transport
            .dispatch_local_packet(&pkt, store)
            .into_iter()
            .map(EngineAction::from)
            .collect())
    }

    /// Toggles an authenticated reaction emoji on a message and broadcasts the update.
    pub fn toggle_reaction(
        &self,
        contact_id_hex: String,
        message_id_hex: String,
        emoji: String,
        now_secs: u64,
    ) -> Result<Vec<EngineAction>, MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let target_id = parse_key16(&message_id_hex)?;
        let EngineInner {
            store,
            identity,
            nickname,
            transport,
        } = &mut *g;
        let id = identity.as_ref().ok_or(MisoError::NoIdentity)?;
        let pkt = messages::send_reaction(id, store, nickname, &ed, target_id, &emoji, now_secs)?;
        Ok(transport
            .dispatch_local_packet(&pkt, store)
            .into_iter()
            .map(EngineAction::from)
            .collect())
    }

    /// Pins or unpins a message locally inside its conversation.
    pub fn set_message_pinned(
        &self,
        message_id_hex: String,
        pinned: bool,
    ) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let mid = parse_key16(&message_id_hex)?;
        if g.store.message(&mid)?.is_none() {
            return Err(MisoError::InvalidInput);
        }
        let mut meta = g.store.msg_meta(&mid)?.unwrap_or_default();
        meta.pinned = pinned;
        g.store.put_msg_meta(&mid, meta)?;
        Ok(())
    }

    /// Encrypts, chunks, stores, and broadcasts a voice message to a contact.
    #[allow(clippy::too_many_arguments)]
    pub fn send_voice_note(
        &self,
        contact_id_hex: String,
        duration_ms: u32,
        mime: String,
        waveform: Vec<u8>,
        data: Vec<u8>,
        now_secs: u64,
    ) -> Result<SendResult, MisoError> {
        self.send_media_internal(
            contact_id_hex,
            MediaKind::Voice,
            "voice-note.m4a".to_string(),
            mime,
            duration_ms,
            waveform,
            data,
            now_secs,
        )
    }

    /// Encrypts, chunks, stores, and broadcasts an image or file attachment to a contact.
    #[allow(clippy::too_many_arguments)]
    pub fn send_file(
        &self,
        contact_id_hex: String,
        media_type: MediaType,
        file_name: String,
        mime: String,
        data: Vec<u8>,
        now_secs: u64,
    ) -> Result<SendResult, MisoError> {
        self.send_media_internal(
            contact_id_hex,
            media_type.into(),
            file_name,
            mime,
            0,
            Vec::new(),
            data,
            now_secs,
        )
    }

    /// Reads a verified decrypted attachment payload from encrypted local storage.
    pub fn read_attachment(&self, transfer_id_hex: String) -> Result<Vec<u8>, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let tid = parse_key16(&transfer_id_hex)?;
        g.store
            .attachment(&tid)?
            .map(|z| z.to_vec())
            .ok_or(MisoError::InvalidInput)
    }

    /// Clears encrypted local attachment cache and returns reclaimed bytes.
    pub fn clear_attachment_cache(&self) -> Result<u64, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        Ok(g.store.clear_all_attachments()?)
    }

    /// Searches decrypted local messages and attachment filenames completely offline.
    pub fn search_messages(&self, query: String, limit: u32) -> Result<Vec<SearchHit>, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let needle = query.trim().to_lowercase();
        if needle.is_empty() {
            return Ok(Vec::new());
        }
        let max_hits = limit.clamp(1, 100) as usize;
        let contacts = g.store.contacts()?;
        let metas = g.store.msg_meta_map()?;
        let mut names = std::collections::BTreeMap::new();
        let mut blocked_set = std::collections::BTreeSet::new();
        for c in &contacts {
            if c.blocked {
                blocked_set.insert(c.bundle.ed25519);
            }
            let hex = to_hex(&c.bundle.ed25519);
            let label = if c.nickname.is_empty() {
                format!("MISO {}", &hex[..8])
            } else {
                c.nickname.clone()
            };
            names.insert(c.bundle.ed25519, (hex, label));
        }

        let mut all = g.store.all_messages()?;
        all.reverse();
        let mut hits = Vec::new();
        for m in all {
            if blocked_set.contains(&m.contact) {
                continue;
            }
            let meta = metas.get(&m.id);
            if meta.is_some_and(|mm| mm.deleted) {
                continue;
            }
            let matches_text = m.text.to_lowercase().contains(&needle);
            let matches_file = meta
                .and_then(|mm| mm.media.as_ref())
                .is_some_and(|md| md.file_name.to_lowercase().contains(&needle));
            if matches_text || matches_file {
                let (cid_hex, cname) = names
                    .get(&m.contact)
                    .cloned()
                    .unwrap_or_else(|| (to_hex(&m.contact), "MISO".to_string()));
                hits.push(SearchHit {
                    contact_id_hex: cid_hex,
                    contact_name: cname,
                    message_id_hex: to_hex(&m.id),
                    text: m.text,
                    timestamp: m.sent_at.max(m.received_at),
                    outgoing: m.outgoing,
                });
                if hits.len() >= max_hits {
                    break;
                }
            }
        }
        Ok(hits)
    }

    pub fn recent_searches(&self) -> Result<Vec<String>, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        Ok(g.store.recent_searches()?)
    }

    pub fn add_recent_search(&self, query: String) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        Ok(g.store.add_recent_search(&query)?)
    }

    pub fn clear_recent_searches(&self) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        Ok(g.store.clear_recent_searches()?)
    }

    /// Returns real device/database/mesh security telemetry (zero fabricated scores).
    pub fn security_status(&self, now_secs: u64) -> Result<SecurityStatus, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let contacts = g.store.contacts()?;
        let verified_contacts = contacts.iter().filter(|c| c.verified && !c.blocked).count() as u32;
        let blocked_contacts = contacts.iter().filter(|c| c.blocked).count() as u32;
        let total_contacts = contacts.iter().filter(|c| !c.blocked).count() as u32;
        let (pending_own, queued_relay) = g.store.packet_counts(now_secs);
        let prefs = g.store.app_prefs()?;
        Ok(SecurityStatus {
            has_identity: g.identity.is_some(),
            total_contacts,
            verified_contacts,
            blocked_contacts,
            total_messages: g.store.message_count(),
            active_sessions: g.store.session_count(),
            pending_own_packets: pending_own,
            queued_relay_packets: queued_relay,
            connected_links: g.transport.ble_link_count() as u32,
            db_size_bytes: g.store.db_size_bytes(),
            attachment_bytes: g.store.attachment_storage_bytes(),
            last_backup_at: prefs.last_backup_at,
            last_backup_size: prefs.last_backup_size,
            invisible_mode: prefs.invisible_mode,
            screenshot_protection: prefs.screenshot_protection,
            app_lock_enabled: prefs.app_lock_enabled,
        })
    }

    pub fn record_backup_exported(&self, now_secs: u64, size_bytes: u64) -> Result<(), MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let mut prefs = g.store.app_prefs()?;
        prefs.last_backup_at = now_secs;
        prefs.last_backup_size = size_bytes;
        g.store.set_app_prefs(&prefs)?;
        Ok(())
    }

    // ---- Unified transport & internet relay ----

    pub fn transport_status(&self) -> TransportStatusInfo {
        let g = self.inner.lock().expect("engine lock");
        let prefs = g.store.app_prefs().unwrap_or_default();
        let (internet_state, internet_error) = match g.transport.internet_status() {
            InternetStatus::Disconnected => (InternetConnectionState::Disconnected, None),
            InternetStatus::Connecting => (InternetConnectionState::Connecting, None),
            InternetStatus::Authenticating => (InternetConnectionState::Authenticating, None),
            InternetStatus::Connected => (InternetConnectionState::Connected, None),
            InternetStatus::Error(e) => (InternetConnectionState::Error, Some(e.clone())),
        };
        TransportStatusInfo {
            transport_mode: g.transport.mode().code(),
            auto_fallback_nearby: g.transport.auto_fallback_nearby(),
            relay_url: prefs.relay_url,
            internet_state,
            internet_error,
            internet_online_contacts: g.transport.internet_online_count() as u32,
            ble_connected_links: g.transport.ble_link_count() as u32,
        }
    }

    pub fn set_transport_mode(
        &self,
        mode: u8,
        now_secs: u64,
    ) -> Result<Vec<EngineAction>, MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let parsed = TransportMode::from_code(mode);
        let mut prefs = g.store.app_prefs()?;
        prefs.transport_mode = parsed.code();
        g.store.set_app_prefs(&prefs)?;
        let EngineInner {
            store, transport, ..
        } = &mut *g;
        Ok(transport
            .set_mode(parsed, store, now_secs)
            .into_iter()
            .map(EngineAction::from)
            .collect())
    }

    pub fn set_auto_fallback_nearby(&self, enabled: bool) -> Result<(), MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let mut prefs = g.store.app_prefs()?;
        prefs.auto_fallback_nearby = enabled;
        g.store.set_app_prefs(&prefs)?;
        g.transport.set_auto_fallback_nearby(enabled);
        Ok(())
    }

    pub fn set_relay_url(&self, url: String) -> Result<String, MisoError> {
        let clean = sanitize_relay_url(&url).ok_or(MisoError::InvalidInput)?;
        let g = self.inner.lock().expect("engine lock");
        let mut prefs = g.store.app_prefs()?;
        prefs.relay_url = clean.clone();
        g.store.set_app_prefs(&prefs)?;
        Ok(clean)
    }

    pub fn on_internet_connecting(&self) -> Vec<EngineAction> {
        let mut g = self.inner.lock().expect("engine lock");
        g.transport
            .on_internet_connecting()
            .into_iter()
            .map(EngineAction::from)
            .collect()
    }

    pub fn on_internet_socket_open(&self) -> Vec<EngineAction> {
        let mut g = self.inner.lock().expect("engine lock");
        g.transport
            .on_internet_socket_open()
            .into_iter()
            .map(EngineAction::from)
            .collect()
    }

    pub fn on_internet_disconnected(&self, error: Option<String>) -> Vec<EngineAction> {
        let mut g = self.inner.lock().expect("engine lock");
        g.transport
            .on_internet_disconnected(error)
            .into_iter()
            .map(EngineAction::from)
            .collect()
    }

    pub fn on_internet_binary_frame(&self, data: Vec<u8>, now_secs: u64) -> Vec<EngineAction> {
        let mut g = self.inner.lock().expect("engine lock");
        let EngineInner {
            store,
            identity,
            nickname,
            transport,
        } = &mut *g;
        let Some(id) = identity.as_mut() else {
            return vec![EngineAction::InternetClose];
        };
        transport
            .on_internet_binary_frame(&data, id, store, nickname, now_secs)
            .into_iter()
            .map(EngineAction::from)
            .collect()
    }

    pub fn refresh_internet_presence(&self, now_secs: u64) -> Vec<EngineAction> {
        let mut g = self.inner.lock().expect("engine lock");
        let EngineInner {
            store, transport, ..
        } = &mut *g;
        transport
            .refresh_internet_presence(store, now_secs)
            .into_iter()
            .map(EngineAction::from)
            .collect()
    }

    // ---- BLE discovery & mesh transport ----

    pub fn discovery_id(&self) -> Vec<u8> {
        let g = self.inner.lock().expect("engine lock");
        g.transport.discovery_id().to_vec()
    }

    pub fn set_discoverable(&self, enabled: bool) {
        let mut g = self.inner.lock().expect("engine lock");
        g.transport.set_discoverable(enabled);
    }

    pub fn is_discoverable(&self) -> bool {
        let g = self.inner.lock().expect("engine lock");
        g.transport.is_discoverable()
    }

    pub fn connected_peers(&self) -> Vec<PeerInfo> {
        let g = self.inner.lock().expect("engine lock");
        let contacts = g.store.contacts().unwrap_or_default();
        g.transport
            .connected_peers()
            .into_iter()
            .map(|p| {
                let contact_id_hex = p.bundle.as_ref().map(|b| to_hex(&b.ed25519));
                let fingerprint = p
                    .bundle
                    .as_ref()
                    .map(|b| crypto::fingerprint_digits(&b.ed25519, &b.curve25519))
                    .unwrap_or_default();
                let known = p
                    .bundle
                    .as_ref()
                    .and_then(|b| contacts.iter().find(|c| c.bundle.ed25519 == b.ed25519));
                PeerInfo {
                    link_id: p.link_id,
                    discovery_id_hex: p.discovery_id.map(|d| to_hex(&d)).unwrap_or_default(),
                    contact_id_hex,
                    nickname: p.nickname,
                    fingerprint,
                    handshake_complete: p.handshake_complete,
                    is_known_contact: known.is_some(),
                    verified: known.map(|c| c.verified).unwrap_or(false),
                    blocked: known.map(|c| c.blocked).unwrap_or(false),
                }
            })
            .collect()
    }

    /// Blocks a connected peer (storing their identity as blocked if announced)
    /// and emits a disconnect action for the link.
    pub fn block_peer(&self, link_id: u64, now_secs: u64) -> Result<Vec<EngineAction>, MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let id = g.identity.as_ref().ok_or(MisoError::NoIdentity)?;
        let peer = g
            .transport
            .connected_peers()
            .into_iter()
            .find(|p| p.link_id == link_id);
        if let Some(p) = peer {
            if let Some(bundle) = p.bundle {
                let mut contact = messages::upsert_contact(
                    &g.store,
                    &id.ed25519(),
                    bundle,
                    &p.nickname,
                    false,
                    now_secs,
                )?;
                contact.blocked = true;
                g.store.put_contact(&contact)?;
            }
        }
        let mut actions: Vec<EngineAction> = g
            .transport
            .on_ble_link_disconnected(link_id)
            .into_iter()
            .map(EngineAction::from)
            .collect();
        actions.push(EngineAction::Disconnect { link_id });
        actions.push(EngineAction::ConversationsChanged);
        Ok(actions)
    }

    /// Saves a currently connected nearby peer (who announced their signed bundle
    /// over an encrypted Noise link) as a local contact so messaging can begin.
    pub fn connect_peer_as_contact(
        &self,
        link_id: u64,
        now_secs: u64,
    ) -> Result<ContactInfo, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let id = g.identity.as_ref().ok_or(MisoError::NoIdentity)?;
        let peer = g
            .transport
            .connected_peers()
            .into_iter()
            .find(|p| p.link_id == link_id)
            .ok_or(MisoError::UnknownContact)?;
        let bundle = peer.bundle.ok_or(MisoError::InvalidInput)?;
        let contact = messages::upsert_contact(
            &g.store,
            &id.ed25519(),
            bundle,
            &peer.nickname,
            false,
            now_secs,
        )?;
        Ok(contact_info(&g.store, &contact, &g.transport))
    }

    pub fn on_link_connected(
        &self,
        link_id: u64,
        initiator: bool,
        mtu_payload: u32,
        now_secs: u64,
    ) -> Vec<EngineAction> {
        let mut g = self.inner.lock().expect("engine lock");
        g.transport
            .on_ble_link_connected(link_id, initiator, mtu_payload as usize, now_secs)
            .into_iter()
            .map(EngineAction::from)
            .collect()
    }

    pub fn on_link_mtu_changed(&self, link_id: u64, mtu_payload: u32) {
        let mut g = self.inner.lock().expect("engine lock");
        g.transport
            .on_ble_link_mtu_changed(link_id, mtu_payload as usize);
    }

    pub fn on_link_disconnected(&self, link_id: u64) -> Vec<EngineAction> {
        let mut g = self.inner.lock().expect("engine lock");
        g.transport
            .on_ble_link_disconnected(link_id)
            .into_iter()
            .map(EngineAction::from)
            .collect()
    }

    pub fn on_link_bytes(&self, link_id: u64, data: Vec<u8>, now_secs: u64) -> Vec<EngineAction> {
        let mut g = self.inner.lock().expect("engine lock");
        let EngineInner {
            store,
            identity,
            nickname,
            transport,
        } = &mut *g;
        let Some(id) = identity.as_mut() else {
            return vec![EngineAction::Disconnect { link_id }];
        };
        transport
            .on_ble_link_bytes(link_id, &data, id, store, nickname, now_secs)
            .into_iter()
            .map(EngineAction::from)
            .collect()
    }

    pub fn tick(&self, now_secs: u64) -> Vec<EngineAction> {
        let mut g = self.inner.lock().expect("engine lock");
        let EngineInner {
            store,
            identity,
            transport,
            ..
        } = &mut *g;
        let Some(id) = identity.as_mut() else {
            return Vec::new();
        };
        let mut actions: Vec<EngineAction> = transport
            .tick(id, store, now_secs)
            .into_iter()
            .map(EngineAction::from)
            .collect();
        if store.prune_disappearing_messages(now_secs).unwrap_or(false) {
            actions.push(EngineAction::ConversationsChanged);
        }
        actions
    }

    pub fn prune_disappearing(&self, now_secs: u64) -> Result<bool, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        Ok(g.store.prune_disappearing_messages(now_secs)?)
    }

    // ---- Backup, restoration & secure deletion ----

    pub fn export_backup(&self, passphrase: String, now_secs: u64) -> Result<Vec<u8>, MisoError> {
        let g = self.inner.lock().expect("engine lock");
        let id = g.identity.as_ref().ok_or(MisoError::NoIdentity)?;
        Ok(backup::export_backup(
            id,
            &g.store,
            &g.nickname,
            &passphrase,
            now_secs,
        )?)
    }

    pub fn restore_backup(
        &self,
        blob: Vec<u8>,
        passphrase: String,
    ) -> Result<LocalIdentityInfo, MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let (id, nick) = backup::restore_backup(&g.store, &blob, &passphrase)?;
        let info = identity_info(&id, &nick);
        g.identity = Some(id);
        g.nickname = nick;
        Ok(info)
    }

    pub fn wipe_all_data(&self) -> Result<(), MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        g.store.wipe()?;
        g.identity = None;
        g.nickname.clear();
        Ok(())
    }
}

impl MisoEngine {
    fn send_message_internal(
        &self,
        contact_id_hex: String,
        text: String,
        reply: Option<(PacketId, String)>,
        now_secs: u64,
    ) -> Result<SendResult, MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let EngineInner {
            store,
            identity,
            nickname,
            transport,
        } = &mut *g;
        let id = identity.as_ref().ok_or(MisoError::NoIdentity)?;
        let (stored, pkt) =
            messages::send_text_with_reply(id, store, nickname, &ed, &text, reply, now_secs)?;
        let actions = transport
            .dispatch_local_packet(&pkt, store)
            .into_iter()
            .map(EngineAction::from)
            .collect();
        let latest = store.message(&stored.id)?.unwrap_or(stored);
        let reply_meta = store.reply_meta_map()?.remove(&latest.id);
        let msg_meta = store.msg_meta(&latest.id)?;
        Ok(SendResult {
            message: message_info_with_meta(&latest, reply_meta.as_ref(), msg_meta.as_ref()),
            actions,
        })
    }

    #[allow(clippy::too_many_arguments)]
    fn send_media_internal(
        &self,
        contact_id_hex: String,
        kind: MediaKind,
        file_name: String,
        mime: String,
        duration_ms: u32,
        waveform: Vec<u8>,
        data: Vec<u8>,
        now_secs: u64,
    ) -> Result<SendResult, MisoError> {
        let mut g = self.inner.lock().expect("engine lock");
        let ed = parse_key32(&contact_id_hex)?;
        let EngineInner {
            store,
            identity,
            nickname,
            transport,
        } = &mut *g;
        let id = identity.as_ref().ok_or(MisoError::NoIdentity)?;
        let (stored, packets) = messages::send_media(
            id,
            store,
            nickname,
            &ed,
            kind,
            &file_name,
            &mime,
            duration_ms,
            &waveform,
            &data,
            now_secs,
        )?;
        let mut actions = Vec::new();
        for pkt in &packets {
            actions.extend(
                transport
                    .dispatch_local_packet(pkt, store)
                    .into_iter()
                    .map(EngineAction::from),
            );
        }
        let latest = store.message(&stored.id)?.unwrap_or(stored);
        let msg_meta = store.msg_meta(&latest.id)?;
        Ok(SendResult {
            message: message_info_with_meta(&latest, None, msg_meta.as_ref()),
            actions,
        })
    }
}

fn identity_info(id: &Identity, nickname: &str) -> LocalIdentityInfo {
    LocalIdentityInfo {
        id_hex: to_hex(&id.ed25519()),
        routing_id_hex: to_hex(&id.routing_id()),
        nickname: nickname.to_string(),
        fingerprint: id.fingerprint(),
        invite_code: identity::encode_invite(&id.bundle(), nickname),
    }
}

fn contact_info(store: &Store, c: &Contact, transport: &TransportManager) -> ContactInfo {
    let prefs = store.contact_prefs(&c.bundle.ed25519).unwrap_or_default();
    contact_info_with_prefs(store, c, &prefs, transport)
}

fn contact_info_with_prefs(
    store: &Store,
    c: &Contact,
    prefs: &ContactPrefs,
    transport: &TransportManager,
) -> ContactInfo {
    let preview = store
        .messages(&c.bundle.ed25519, 1)
        .ok()
        .and_then(|mut v| v.pop())
        .map(|m| m.text)
        .unwrap_or_default();
    ContactInfo {
        id_hex: to_hex(&c.bundle.ed25519),
        nickname: c.nickname.clone(),
        fingerprint: crypto::fingerprint_digits(&c.bundle.ed25519, &c.bundle.curve25519),
        verified: c.verified,
        blocked: c.blocked,
        pinned: prefs.pinned,
        archived: prefs.archived,
        muted: prefs.muted,
        disappearing_secs: prefs.disappearing_secs,
        unread: c.unread,
        last_activity: c.last_activity,
        last_message_preview: preview,
        online_internet: transport.is_contact_online_internet(&c.bundle.ed25519),
        nearby_connected: transport.is_contact_nearby_connected(&c.bundle.ed25519),
    }
}

fn message_info_with_meta(
    m: &StoredMessage,
    reply: Option<&ReplyMeta>,
    meta: Option<&MessageMeta>,
) -> MessageInfo {
    let reactions = meta
        .map(|mm| {
            mm.reactions
                .iter()
                .map(|(emoji, list)| ReactionInfo {
                    emoji: emoji.clone(),
                    count: list.len() as u32,
                    reacted_by_me: list.iter().any(|r| r == "me"),
                })
                .collect()
        })
        .unwrap_or_default();
    let media = meta.and_then(|mm| mm.media.as_ref()).map(media_info);
    MessageInfo {
        id_hex: to_hex(&m.id),
        contact_id_hex: to_hex(&m.contact),
        outgoing: m.outgoing,
        text: m.text.clone(),
        sent_at: m.sent_at,
        received_at: m.received_at,
        status: m.status.into(),
        reply_to_id_hex: reply.map(|r| to_hex(&r.reply_to_id)),
        reply_quote: reply.map(|r| r.quote.clone()),
        edited_at: meta.and_then(|mm| mm.edited_at),
        deleted: meta.is_some_and(|mm| mm.deleted),
        pinned: meta.is_some_and(|mm| mm.pinned),
        reactions,
        media,
    }
}

fn media_info(md: &MediaMeta) -> MediaInfo {
    MediaInfo {
        transfer_id_hex: to_hex(&md.transfer_id),
        media_type: md.kind.into(),
        file_name: md.file_name.clone(),
        mime: md.mime.clone(),
        total_size: md.total_size,
        duration_ms: md.duration_ms,
        waveform: md.waveform.clone(),
        received_chunks: md.received_chunks,
        total_chunks: md.total_chunks,
        verified: md.verified,
    }
}

fn parse_key16(hex: &str) -> Result<PacketId, MisoError> {
    if hex.len() != 32 {
        return Err(MisoError::InvalidInput);
    }
    let mut out = [0u8; 16];
    for (i, slot) in out.iter_mut().enumerate() {
        *slot =
            u8::from_str_radix(&hex[i * 2..i * 2 + 2], 16).map_err(|_| MisoError::InvalidInput)?;
    }
    Ok(out)
}

fn to_hex(bytes: &[u8]) -> String {
    let mut s = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        use std::fmt::Write;
        let _ = write!(&mut s, "{b:02x}");
    }
    s
}

fn parse_key32(hex: &str) -> Result<[u8; 32], MisoError> {
    if hex.len() != 64 {
        return Err(MisoError::InvalidInput);
    }
    let mut out = [0u8; 32];
    for (i, slot) in out.iter_mut().enumerate() {
        *slot =
            u8::from_str_radix(&hex[i * 2..i * 2 + 2], 16).map_err(|_| MisoError::InvalidInput)?;
    }
    Ok(out)
}

#[cfg(test)]
mod integration_tests {
    use super::*;
    use crate::storage::tests::temp_db;

    fn pump(
        a: &MisoEngine,
        a_link: u64,
        b: &MisoEngine,
        b_link: u64,
        mut init: Vec<EngineAction>,
        now: u64,
    ) {
        let mut to_b = Vec::new();
        let mut to_a = Vec::new();
        for act in init.drain(..) {
            if let EngineAction::SendChunks { link_id, chunks } = act {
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
            for c in std::mem::take(&mut to_b) {
                for act in b.on_link_bytes(b_link, c, now) {
                    if let EngineAction::SendChunks { link_id, chunks } = act {
                        if link_id == b_link {
                            to_a.extend(chunks);
                        }
                    }
                }
            }
            for c in std::mem::take(&mut to_a) {
                for act in a.on_link_bytes(a_link, c, now) {
                    if let EngineAction::SendChunks { link_id, chunks } = act {
                        if link_id == a_link {
                            to_b.extend(chunks);
                        }
                    }
                }
            }
        }
    }

    #[test]
    fn full_lifecycle_restart_direct_ble_and_safety_numbers() {
        let now = 5_000_000;
        let db_a = temp_db().to_string_lossy().to_string();
        let db_b = temp_db().to_string_lossy().to_string();
        let key_a = vec![11u8; 32];
        let key_b = vec![22u8; 32];

        let a = MisoEngine::open(db_a.clone(), key_a.clone(), now).unwrap();
        let b = MisoEngine::open(db_b.clone(), key_b.clone(), now).unwrap();
        assert!(!a.has_identity());

        let id_a = a.create_identity("Alice".into(), now).unwrap();
        let id_b = b.create_identity("Bob".into(), now).unwrap();
        assert!(a.has_identity());

        // Switch both devices to Nearby Bluetooth mode for direct BLE testing.
        a.set_transport_mode(1, now).unwrap();
        b.set_transport_mode(1, now).unwrap();

        // Direct BLE link establishes encrypted Noise transport and exchanges Hello bundles.
        let mut init = a.on_link_connected(1, true, 23, now);
        init.extend(b.on_link_connected(2, false, 23, now));
        pump(&a, 1, &b, 2, init, now);

        let a_peers = a.connected_peers();
        assert_eq!(a_peers.len(), 1);
        assert!(a_peers[0].handshake_complete);
        assert_eq!(a_peers[0].nickname, "Bob");

        // Alice connects to Bob from the nearby peer list.
        let bob_contact = a.connect_peer_as_contact(1, now).unwrap();
        assert_eq!(bob_contact.id_hex, id_b.id_hex);
        let alice_contact = b.connect_peer_as_contact(2, now).unwrap();
        assert_eq!(alice_contact.id_hex, id_a.id_hex);

        // Both devices compute the exact same 60-digit safety number.
        assert_eq!(
            a.safety_number(id_b.id_hex.clone()).unwrap(),
            b.safety_number(id_a.id_hex.clone()).unwrap()
        );

        // Send message over the live BLE link.
        let res = a
            .send_message(id_b.id_hex.clone(), "direct ble works!".into(), now + 1)
            .unwrap();
        assert_eq!(res.message.status, MessageStatus::Sent);
        pump(&a, 1, &b, 2, res.actions, now + 2);

        // Bob received the message and Alice received the delivery confirmation.
        let b_msgs = b.messages(id_a.id_hex.clone(), 10).unwrap();
        assert_eq!(b_msgs.len(), 1);
        assert_eq!(b_msgs[0].text, "direct ble works!");
        let a_msgs = a.messages(id_b.id_hex.clone(), 10).unwrap();
        assert_eq!(a_msgs[0].status, MessageStatus::Delivered);

        // Simulate app restart on both devices.
        drop(a);
        drop(b);
        let a2 = MisoEngine::open(db_a, key_a, now + 10).unwrap();
        let b2 = MisoEngine::open(db_b, key_b, now + 10).unwrap();
        assert_eq!(a2.local_identity().unwrap().id_hex, id_a.id_hex);
        assert_eq!(
            b2.messages(id_a.id_hex.clone(), 10).unwrap()[0].text,
            "direct ble works!"
        );

        // Disconnect and verify peer list clears.
        a2.on_link_connected(10, true, 185, now + 11);
        assert_eq!(a2.connected_peers().len(), 1);
        a2.on_link_disconnected(10);
        assert!(a2.connected_peers().is_empty());
    }

    #[test]
    fn qr_invite_and_wipe_all_data() {
        let now = 6_000_000;
        let a = MisoEngine::open(temp_db().to_string_lossy().into(), vec![1; 32], now).unwrap();
        let b = MisoEngine::open(temp_db().to_string_lossy().into(), vec![2; 32], now).unwrap();
        let id_a = a.create_identity("Alice".into(), now).unwrap();
        b.create_identity("Bob".into(), now).unwrap();

        let invite = a.export_invite().unwrap();
        let c = b.accept_invite(invite, now).unwrap();
        assert_eq!(c.id_hex, id_a.id_hex);
        assert!(c.verified);

        b.wipe_all_data().unwrap();
        assert!(!b.has_identity());
        assert!(b.contacts().unwrap().is_empty());
    }

    #[test]
    fn conversation_prefs_replies_local_delete_and_disappearing() {
        let now = 7_000_000;
        let a = MisoEngine::open(temp_db().to_string_lossy().into(), vec![3; 32], now).unwrap();
        let b = MisoEngine::open(temp_db().to_string_lossy().into(), vec![4; 32], now).unwrap();
        let id_a = a.create_identity("Alice".into(), now).unwrap();
        let id_b = b.create_identity("Bob".into(), now).unwrap();

        let invite_b = b.export_invite().unwrap();
        a.accept_invite(invite_b, now).unwrap();
        let invite_a = a.export_invite().unwrap();
        b.accept_invite(invite_a, now).unwrap();

        // Pin, mute, archive, unarchive
        a.set_contact_pinned(id_b.id_hex.clone(), true).unwrap();
        a.set_contact_muted(id_b.id_hex.clone(), true).unwrap();
        let c = &a.contacts().unwrap()[0];
        assert!(c.pinned);
        assert!(c.muted);
        assert!(!c.archived);

        a.set_contact_archived(id_b.id_hex.clone(), true).unwrap();
        let c2 = &a.contacts().unwrap()[0];
        assert!(c2.archived);
        assert!(!c2.pinned);
        a.set_contact_archived(id_b.id_hex.clone(), false).unwrap();

        // App preferences persist
        a.set_app_preferences(AppPreferences {
            theme_mode: 2,
            accent_color_argb: 0xFF477A76,
            app_lock_enabled: true,
            app_lock_timeout_secs: 300,
            hide_notification_previews: true,
            notification_preview_mode: 0,
            notifications_enabled: false,
            default_disappearing_secs: 3600,
            screenshot_protection: true,
            invisible_mode: false,
            message_text_scale: 2,
            haptics_enabled: false,
            reduced_motion: true,
            last_backup_at: 0,
            last_backup_size: 0,
            transport_mode: 0,
            auto_fallback_nearby: true,
            relay_url: "wss://relay.example.org/ws".into(),
        })
        .unwrap();
        let prefs = a.app_preferences().unwrap();
        assert_eq!(prefs.theme_mode, 2);
        assert_eq!(prefs.accent_color_argb, 0xFF477A76);
        assert!(prefs.app_lock_enabled);
        assert_eq!(prefs.app_lock_timeout_secs, 300);
        assert!(prefs.screenshot_protection);
        assert_eq!(prefs.message_text_scale, 2);
        assert_eq!(prefs.transport_mode, 0);
        assert!(prefs.auto_fallback_nearby);
        assert_eq!(prefs.relay_url, "wss://relay.example.org/ws");
        assert!(!prefs.haptics_enabled);
        assert!(prefs.reduced_motion);
        assert!(!prefs.notifications_enabled);
        assert_eq!(prefs.default_disappearing_secs, 3600);

        // Send message + reply over live link
        a.set_transport_mode(1, now).unwrap();
        b.set_transport_mode(1, now).unwrap();
        let mut init = a.on_link_connected(1, true, 185, now);
        init.extend(b.on_link_connected(2, false, 185, now));
        pump(&a, 1, &b, 2, init, now);

        let first = a
            .send_message(id_b.id_hex.clone(), "hello".into(), now + 1)
            .unwrap();
        pump(&a, 1, &b, 2, first.actions, now + 2);

        let reply = b
            .send_reply(
                id_a.id_hex.clone(),
                "hi back".into(),
                first.message.id_hex.clone(),
                "hello".into(),
                now + 3,
            )
            .unwrap();
        pump(&a, 1, &b, 2, reply.actions, now + 4);

        let a_msgs = a.messages(id_b.id_hex.clone(), 20).unwrap();
        assert_eq!(a_msgs.len(), 2);
        assert_eq!(a_msgs[1].text, "hi back");
        assert_eq!(
            a_msgs[1].reply_to_id_hex.as_deref(),
            Some(first.message.id_hex.as_str())
        );
        assert_eq!(a_msgs[1].reply_quote.as_deref(), Some("hello"));

        // Delete single message locally
        a.delete_message_local(a_msgs[0].id_hex.clone()).unwrap();
        assert_eq!(a.messages(id_b.id_hex.clone(), 20).unwrap().len(), 1);

        // Disappearing messages prune when timer expires
        a.set_contact_disappearing(id_b.id_hex.clone(), 60).unwrap();
        assert!(!a.prune_disappearing(now + 10).unwrap());
        assert!(a.prune_disappearing(now + 100).unwrap());
        assert!(a.messages(id_b.id_hex.clone(), 20).unwrap().is_empty());

        // Clear conversation history keeps contact intact
        let another = a
            .send_message(id_b.id_hex.clone(), "temp".into(), now + 110)
            .unwrap();
        assert_eq!(another.message.text, "temp");
        a.clear_conversation(id_b.id_hex.clone()).unwrap();
        assert!(a.messages(id_b.id_hex.clone(), 20).unwrap().is_empty());
        assert_eq!(a.contacts().unwrap().len(), 1);

        // Block peer disconnects and marks contact blocked
        let actions = a.block_peer(1, now + 120).unwrap();
        assert!(actions
            .iter()
            .any(|act| matches!(act, EngineAction::Disconnect { link_id: 1 })));
        assert!(a.contacts().unwrap()[0].blocked);
    }

    #[test]
    fn edits_deletes_reactions_pins_search_media_and_telemetry() {
        let now = 8_000_000;
        let a = MisoEngine::open(temp_db().to_string_lossy().into(), vec![5; 32], now).unwrap();
        let b = MisoEngine::open(temp_db().to_string_lossy().into(), vec![6; 32], now).unwrap();
        let id_a = a.create_identity("Alice".into(), now).unwrap();
        let id_b = b.create_identity("Bob".into(), now).unwrap();

        a.accept_invite(b.export_invite().unwrap(), now).unwrap();
        b.accept_invite(a.export_invite().unwrap(), now).unwrap();

        // Custom local nickname does not change identity
        a.set_contact_nickname(id_b.id_hex.clone(), "Bobby".into())
            .unwrap();
        assert_eq!(a.contacts().unwrap()[0].nickname, "Bobby");

        a.set_transport_mode(1, now).unwrap();
        b.set_transport_mode(1, now).unwrap();
        let mut init = a.on_link_connected(1, true, 185, now);
        init.extend(b.on_link_connected(2, false, 185, now));
        pump(&a, 1, &b, 2, init, now);

        // Send a message, edit it, react to it, pin it, search it
        let sent = a
            .send_message(id_b.id_hex.clone(), "original draft".into(), now + 1)
            .unwrap();
        pump(&a, 1, &b, 2, sent.actions, now + 2);

        let edited = a
            .edit_message(
                id_b.id_hex.clone(),
                sent.message.id_hex.clone(),
                "revised sapphire message".into(),
                now + 3,
            )
            .unwrap();
        pump(&a, 1, &b, 2, edited.actions, now + 4);

        let b_msgs = b.messages(id_a.id_hex.clone(), 20).unwrap();
        assert_eq!(b_msgs[0].text, "revised sapphire message");
        assert!(b_msgs[0].edited_at.is_some());

        // Non-sender cannot edit Alice's message on Bob's side
        assert!(b
            .edit_message(
                id_a.id_hex.clone(),
                sent.message.id_hex.clone(),
                "hijack".into(),
                now + 5,
            )
            .is_err());

        // Bob reacts with 👍, synced back to Alice
        let react_acts = b
            .toggle_reaction(
                id_a.id_hex.clone(),
                sent.message.id_hex.clone(),
                "👍".into(),
                now + 6,
            )
            .unwrap();
        pump(&a, 1, &b, 2, react_acts, now + 7);
        let a_msgs = a.messages(id_b.id_hex.clone(), 20).unwrap();
        assert_eq!(a_msgs[0].reactions.len(), 1);
        assert_eq!(a_msgs[0].reactions[0].emoji, "👍");
        assert_eq!(a_msgs[0].reactions[0].count, 1);

        // Pin & local full-text search
        a.set_message_pinned(sent.message.id_hex.clone(), true)
            .unwrap();
        assert!(a.messages(id_b.id_hex.clone(), 20).unwrap()[0].pinned);

        let hits = a.search_messages("sapphire".into(), 20).unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].message_id_hex, sent.message.id_hex);
        a.add_recent_search("sapphire".into()).unwrap();
        assert_eq!(a.recent_searches().unwrap(), vec!["sapphire".to_string()]);
        a.clear_recent_searches().unwrap();
        assert!(a.recent_searches().unwrap().is_empty());

        // Encrypted multi-chunk file transfer with SHA-256 verification (15 KiB -> 3 chunks)
        let payload: Vec<u8> = (0..15_000).map(|i| (i * 17 % 251) as u8).collect();
        let file_res = a
            .send_file(
                id_b.id_hex.clone(),
                MediaType::File,
                "field-notes.bin".into(),
                "application/octet-stream".into(),
                payload.clone(),
                now + 10,
            )
            .unwrap();
        pump(&a, 1, &b, 2, file_res.actions, now + 11);

        let b_msgs_after = b.messages(id_a.id_hex.clone(), 20).unwrap();
        let media_msg = b_msgs_after
            .iter()
            .find(|m| m.media.is_some())
            .expect("received media message");
        let md = media_msg.media.as_ref().unwrap();
        assert!(md.verified);
        assert_eq!(md.file_name, "field-notes.bin");
        assert_eq!(md.total_chunks, 3);
        let decrypted_blob = b.read_attachment(md.transfer_id_hex.clone()).unwrap();
        assert_eq!(decrypted_blob, payload);

        // Authenticated delete for everyone
        let del_acts = a
            .delete_message_for_everyone(id_b.id_hex.clone(), sent.message.id_hex.clone(), now + 15)
            .unwrap();
        pump(&a, 1, &b, 2, del_acts, now + 16);
        let b_deleted = b
            .messages(id_a.id_hex.clone(), 20)
            .unwrap()
            .into_iter()
            .find(|m| m.id_hex == sent.message.id_hex)
            .unwrap();
        assert!(b_deleted.deleted);

        // Security telemetry reflects real counts
        let sec = a.security_status(now + 20).unwrap();
        assert!(sec.has_identity);
        assert_eq!(sec.total_contacts, 1);
        assert_eq!(sec.verified_contacts, 1);
        assert_eq!(sec.connected_links, 1);
        assert!(sec.attachment_bytes >= payload.len() as u64);
    }
}
