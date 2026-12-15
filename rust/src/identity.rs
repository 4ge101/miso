//! Local cryptographic identity.
//!
//! An identity is a vodozemac Olm [`Account`] (Ed25519 signing key and
//! Curve25519 identity key), a signed Curve25519 *prekey* (Olm fallback key)
//! used by others to start sessions while we are offline, and an X25519
//! *mailbox* key used as the HPKE recipient key for relayed envelopes.
//! All private material stays on this device; only [`SignedBundle`] (public
//! keys + signature) is ever shared.

use base64::Engine;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use vodozemac::olm::{Account, AccountPickle};
use vodozemac::{Ed25519PublicKey, Ed25519Signature};
use zeroize::Zeroizing;

use crate::crypto;
use crate::protocol::sanitize_nickname;

/// Opaque 32-byte mailbox routing identifier derived from a user's Ed25519 public key.
/// Used by the internet relay to route encrypted envelopes without accounts or usernames.
pub type RoutingId = [u8; 32];

/// Derives the deterministic mailbox routing identifier for an Ed25519 identity public key.
pub fn routing_id_for_ed25519(ed25519: &[u8; 32]) -> RoutingId {
    let mut h = Sha256::new();
    h.update(b"MISO-relay-route-v1");
    h.update(ed25519);
    h.finalize().into()
}

fn relay_auth_payload(nonce: &[u8; 32], routing_id: &RoutingId) -> Vec<u8> {
    let mut msg = Vec::with_capacity(84);
    msg.extend_from_slice(b"MISO-relay-auth-v1");
    msg.extend_from_slice(nonce);
    msg.extend_from_slice(routing_id);
    msg
}

/// Verifies a client's Ed25519 challenge-response signature for internet relay authentication.
pub fn verify_relay_auth(ed25519: &[u8; 32], nonce: &[u8; 32], signature: &[u8]) -> bool {
    let Ok(key) = Ed25519PublicKey::from_slice(ed25519) else {
        return false;
    };
    let Ok(sig) = Ed25519Signature::from_slice(signature) else {
        return false;
    };
    let routing_id = routing_id_for_ed25519(ed25519);
    let payload = relay_auth_payload(nonce, &routing_id);
    key.verify(&payload, &sig).is_ok()
}

/// The signed prekey is replaced after this long. The previous one is kept,
/// so bundles stay usable for up to two rotation periods.
pub const PREKEY_ROTATION_SECS: u64 = 30 * 24 * 3600;
const INVITE_PREFIX: &str = "miso:1:";
const MAX_INVITE_LEN: usize = 1024;

/// Public keys of an identity, signed by its Ed25519 key.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct SignedBundle {
    pub ed25519: [u8; 32],
    pub curve25519: [u8; 32],
    pub mailbox: [u8; 32],
    pub prekey: [u8; 32],
    pub prekey_created: u64,
    pub signature: Vec<u8>,
}

impl SignedBundle {
    fn signed_bytes(&self) -> Vec<u8> {
        let mut m = Vec::with_capacity(160);
        m.extend_from_slice(b"MISO-bundle-v1");
        m.extend_from_slice(&self.ed25519);
        m.extend_from_slice(&self.curve25519);
        m.extend_from_slice(&self.mailbox);
        m.extend_from_slice(&self.prekey);
        m.extend_from_slice(&self.prekey_created.to_be_bytes());
        m
    }

    pub fn verify(&self) -> bool {
        let Ok(key) = Ed25519PublicKey::from_slice(&self.ed25519) else {
            return false;
        };
        let Ok(sig) = Ed25519Signature::from_slice(&self.signature) else {
            return false;
        };
        key.verify(&self.signed_bytes(), &sig).is_ok()
    }

    /// Same long-term identity (both permanent keys equal).
    pub fn same_identity(&self, other: &SignedBundle) -> bool {
        self.ed25519 == other.ed25519 && self.curve25519 == other.curve25519
    }
}

/// Invitation exchanged in person (QR code).
#[derive(Serialize, Deserialize, Clone, Debug)]
struct Invite {
    bundle: SignedBundle,
    nickname: String,
}

pub fn encode_invite(bundle: &SignedBundle, nickname: &str) -> String {
    let invite = Invite {
        bundle: bundle.clone(),
        nickname: nickname.to_string(),
    };
    let bytes = crate::protocol::encode(&invite);
    format!(
        "{INVITE_PREFIX}{}",
        base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(bytes)
    )
}

/// Parses and verifies an invitation. Returns the bundle and sanitised nickname.
pub fn decode_invite(code: &str) -> Option<(SignedBundle, String)> {
    let code = code.trim();
    if code.len() > MAX_INVITE_LEN {
        return None;
    }
    let body = code.strip_prefix(INVITE_PREFIX)?;
    let bytes = base64::engine::general_purpose::URL_SAFE_NO_PAD
        .decode(body)
        .ok()?;
    let invite: Invite = crate::protocol::decode(&bytes).ok()?;
    invite
        .bundle
        .verify()
        .then(|| (invite.bundle, sanitize_nickname(&invite.nickname)))
}

pub struct Identity {
    account: Account,
    mailbox_secret: Zeroizing<[u8; 32]>,
    prekey: [u8; 32],
    prekey_created: u64,
}

#[derive(Serialize, Deserialize)]
struct IdentityPickle {
    account: AccountPickle,
    mailbox_secret: [u8; 32],
    prekey: [u8; 32],
    prekey_created: u64,
}

impl Identity {
    pub fn generate(now: u64) -> Self {
        let account = Account::new();
        let (mailbox_secret, _) = crypto::generate_mailbox_key();
        let mut id = Identity {
            account,
            mailbox_secret,
            prekey: [0; 32],
            prekey_created: 0,
        };
        id.new_prekey(now);
        id
    }

    fn new_prekey(&mut self, now: u64) {
        self.account.generate_fallback_key();
        let key = self
            .account
            .fallback_key()
            .into_values()
            .next()
            .expect("a freshly generated fallback key is unpublished");
        self.account.mark_keys_as_published();
        self.prekey = key.to_bytes();
        self.prekey_created = now;
    }

    /// Rotates the signed prekey if it is older than [`PREKEY_ROTATION_SECS`].
    pub fn rotate_prekey_if_due(&mut self, now: u64) -> bool {
        if now.saturating_sub(self.prekey_created) >= PREKEY_ROTATION_SECS {
            self.new_prekey(now);
            true
        } else {
            false
        }
    }

    pub fn account(&self) -> &Account {
        &self.account
    }

    pub fn account_mut(&mut self) -> &mut Account {
        &mut self.account
    }

    pub fn mailbox_secret(&self) -> &[u8; 32] {
        &self.mailbox_secret
    }

    pub fn ed25519(&self) -> [u8; 32] {
        *self.account.ed25519_key().as_bytes()
    }

    pub fn routing_id(&self) -> RoutingId {
        routing_id_for_ed25519(&self.ed25519())
    }

    /// Signs a relay server challenge nonce to prove ownership of this routing mailbox
    /// without any account registration, username, or password.
    pub fn sign_relay_auth(&self, nonce: &[u8; 32]) -> Vec<u8> {
        let payload = relay_auth_payload(nonce, &self.routing_id());
        self.account.sign(payload).to_bytes().to_vec()
    }

    pub fn curve25519(&self) -> [u8; 32] {
        self.account.curve25519_key().to_bytes()
    }

    pub fn bundle(&self) -> SignedBundle {
        let mut b = SignedBundle {
            ed25519: self.ed25519(),
            curve25519: self.curve25519(),
            mailbox: crypto::mailbox_public(&self.mailbox_secret).expect("valid mailbox key"),
            prekey: self.prekey,
            prekey_created: self.prekey_created,
            signature: Vec::new(),
        };
        b.signature = self.account.sign(b.signed_bytes()).to_bytes().to_vec();
        b
    }

    pub fn fingerprint(&self) -> String {
        crypto::fingerprint_digits(&self.ed25519(), &self.curve25519())
    }

    pub fn safety_number_with(&self, other: &SignedBundle) -> String {
        crypto::safety_number(
            (&self.ed25519(), &self.curve25519()),
            (&other.ed25519, &other.curve25519),
        )
    }

    /// Serialised private state. Callers must encrypt it before it touches disk.
    pub fn to_secret_bytes(&self) -> Zeroizing<Vec<u8>> {
        let pickle = IdentityPickle {
            account: self.account.pickle(),
            mailbox_secret: *self.mailbox_secret,
            prekey: self.prekey,
            prekey_created: self.prekey_created,
        };
        Zeroizing::new(serde_json::to_vec(&pickle).expect("pickle serialisation"))
    }

    pub fn from_secret_bytes(bytes: &[u8]) -> Option<Self> {
        let pickle: IdentityPickle = serde_json::from_slice(bytes).ok()?;
        let id = Identity {
            account: Account::from_pickle(pickle.account),
            mailbox_secret: Zeroizing::new(pickle.mailbox_secret),
            prekey: pickle.prekey,
            prekey_created: pickle.prekey_created,
        };
        // Reject inconsistent state rather than signing a broken bundle.
        crypto::mailbox_public(&id.mailbox_secret).ok()?;
        Some(id)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn identities_are_unique_and_bundles_verify() {
        let a = Identity::generate(1000);
        let b = Identity::generate(1000);
        assert_ne!(a.ed25519(), b.ed25519());
        assert_ne!(a.curve25519(), b.curve25519());
        assert_ne!(a.mailbox_secret(), b.mailbox_secret());
        assert!(a.bundle().verify());
        assert_eq!(a.fingerprint().len(), 30);
    }

    #[test]
    fn tampered_bundles_fail_verification() {
        let a = Identity::generate(1000);
        let good = a.bundle();
        let mut t = good.clone();
        t.mailbox[0] ^= 1;
        assert!(!t.verify());
        let mut t = good.clone();
        t.prekey_created += 1;
        assert!(!t.verify());
        let mut t = good.clone();
        t.signature.pop();
        assert!(!t.verify());
        // Substituting someone else's signing key does not verify either.
        let mut t = good;
        t.ed25519 = Identity::generate(0).ed25519();
        assert!(!t.verify());
    }

    #[test]
    fn identity_persists_through_serialisation() {
        let a = Identity::generate(1000);
        let restored = Identity::from_secret_bytes(&a.to_secret_bytes()).unwrap();
        assert_eq!(a.bundle().ed25519, restored.bundle().ed25519);
        assert_eq!(a.bundle().mailbox, restored.bundle().mailbox);
        assert_eq!(a.bundle().prekey, restored.bundle().prekey);
        assert!(Identity::from_secret_bytes(b"{}").is_none());
    }

    #[test]
    fn prekey_rotation() {
        let mut a = Identity::generate(0);
        let old = a.bundle().prekey;
        assert!(!a.rotate_prekey_if_due(PREKEY_ROTATION_SECS - 1));
        assert!(a.rotate_prekey_if_due(PREKEY_ROTATION_SECS));
        let new = a.bundle();
        assert_ne!(old, new.prekey);
        assert!(new.verify());
    }

    #[test]
    fn invites_roundtrip_and_reject_garbage() {
        let a = Identity::generate(5);
        let code = encode_invite(&a.bundle(), "Ana\u{7}");
        let (bundle, nick) = decode_invite(&code).unwrap();
        assert_eq!(bundle, a.bundle());
        assert_eq!(nick, "Ana");
        assert!(decode_invite("miso:1:AAAA").is_none());
        assert!(decode_invite("https://example.com").is_none());
        let mut chars: Vec<char> = code.chars().collect();
        let i = chars.len() - 10;
        chars[i] = if chars[i] == 'A' { 'B' } else { 'A' };
        assert!(decode_invite(&chars.into_iter().collect::<String>()).is_none());
    }
}
