//! Cryptographic building blocks. Nothing here is a new construction:
//!
//! * [`seal_envelope`] / [`open_envelope`]: RFC 9180 HPKE, base mode,
//!   DHKEM(X25519, HKDF-SHA256) + HKDF-SHA256 + ChaCha20-Poly1305.
//! * [`StoreKeys`]: XChaCha20-Poly1305 with random 192-bit nonces for data at
//!   rest, keys derived with HKDF-SHA256 from a 256-bit master key that is
//!   wrapped by the Android Keystore.
//! * [`derive_backup_key`][] — Argon2id.
//! * [`safety_number`][] — iterated SHA-512 numeric fingerprint (same idea as
//!   Signal's safety numbers).

use chacha20poly1305::aead::{Aead, KeyInit, Payload};
use chacha20poly1305::{XChaCha20Poly1305, XNonce};
use hmac::{Hmac, Mac};
use hpke::kem::X25519HkdfSha256;
use hpke::{Deserializable, Kem as _, OpModeR, OpModeS, Serializable};
use sha2::{Digest, Sha256, Sha512};
use zeroize::Zeroizing;

type HpkeKem = X25519HkdfSha256;
type HpkeKdf = hpke::kdf::HkdfSha256;
type HpkeAead = hpke::aead::ChaCha20Poly1305;

const ENVELOPE_INFO: &[u8] = b"MISO-envelope-v1";
const ENC_LEN: usize = 32;
const NONCE_LEN: usize = 24;
/// Envelope plaintexts are padded to one of these sizes so relays cannot
/// infer message length.
const PAD_BUCKETS: [usize; 6] = [512, 1024, 2048, 4096, 8192, 12 * 1024 - 64];
pub const MAX_ENVELOPE_PLAINTEXT: usize = PAD_BUCKETS[PAD_BUCKETS.len() - 1] - 4;

#[derive(Debug, thiserror::Error, PartialEq, Eq)]
pub enum CryptoError {
    #[error("invalid key")]
    InvalidKey,
    #[error("payload too large")]
    TooLarge,
    #[error("authentication failed")]
    Authentication,
}

pub fn random_bytes<const N: usize>() -> [u8; N] {
    let mut out = [0u8; N];
    // An unavailable OS RNG is unrecoverable; never fall back to a weak source.
    getrandom::fill(&mut out).expect("operating system RNG unavailable");
    out
}

/// Generates an X25519 key pair for HPKE. Returns (secret, public).
pub fn generate_mailbox_key() -> (Zeroizing<[u8; 32]>, [u8; 32]) {
    let (sk, pk) = HpkeKem::gen_keypair();
    let mut secret = Zeroizing::new([0u8; 32]);
    secret.copy_from_slice(&sk.to_bytes());
    let mut public = [0u8; 32];
    public.copy_from_slice(&pk.to_bytes());
    (secret, public)
}

pub fn mailbox_public(secret: &[u8; 32]) -> Result<[u8; 32], CryptoError> {
    let sk = <HpkeKem as hpke::Kem>::PrivateKey::from_bytes(secret)
        .map_err(|_| CryptoError::InvalidKey)?;
    let mut public = [0u8; 32];
    public.copy_from_slice(&HpkeKem::sk_to_pk(&sk).to_bytes());
    Ok(public)
}

fn pad(plaintext: &[u8]) -> Result<Zeroizing<Vec<u8>>, CryptoError> {
    let needed = plaintext.len() + 4;
    let size = PAD_BUCKETS
        .iter()
        .copied()
        .find(|b| *b >= needed)
        .ok_or(CryptoError::TooLarge)?;
    let mut out = Zeroizing::new(Vec::with_capacity(size));
    out.extend_from_slice(&(plaintext.len() as u32).to_be_bytes());
    out.extend_from_slice(plaintext);
    out.resize(size, 0);
    Ok(out)
}

fn unpad(padded: &[u8]) -> Option<Zeroizing<Vec<u8>>> {
    let len = u32::from_be_bytes(padded.get(..4)?.try_into().ok()?) as usize;
    let body = padded.get(4..4 + len)?;
    Some(Zeroizing::new(body.to_vec()))
}

/// Encrypts `plaintext` so that only the holder of the secret matching
/// `recipient` can read it. `aad` is authenticated but not encrypted.
pub fn seal_envelope(
    recipient: &[u8; 32],
    aad: &[u8],
    plaintext: &[u8],
) -> Result<Vec<u8>, CryptoError> {
    let pk = <HpkeKem as hpke::Kem>::PublicKey::from_bytes(recipient)
        .map_err(|_| CryptoError::InvalidKey)?;
    let padded = pad(plaintext)?;
    let (enc, ct) = hpke::single_shot_seal::<HpkeAead, HpkeKdf, HpkeKem>(
        &OpModeS::Base,
        &pk,
        ENVELOPE_INFO,
        &padded,
        aad,
    )
    .map_err(|_| CryptoError::InvalidKey)?;
    let mut out = Vec::with_capacity(ENC_LEN + ct.len());
    out.extend_from_slice(&enc.to_bytes());
    out.extend_from_slice(&ct);
    Ok(out)
}

/// Returns `None` if the envelope is not addressed to `secret` or was modified.
pub fn open_envelope(secret: &[u8; 32], aad: &[u8], sealed: &[u8]) -> Option<Zeroizing<Vec<u8>>> {
    if sealed.len() <= ENC_LEN + 16 {
        return None;
    }
    let sk = <HpkeKem as hpke::Kem>::PrivateKey::from_bytes(secret).ok()?;
    let enc = <HpkeKem as hpke::Kem>::EncappedKey::from_bytes(&sealed[..ENC_LEN]).ok()?;
    let padded = Zeroizing::new(
        hpke::single_shot_open::<HpkeAead, HpkeKdf, HpkeKem>(
            &OpModeR::Base,
            &sk,
            &enc,
            ENVELOPE_INFO,
            &sealed[ENC_LEN..],
            aad,
        )
        .ok()?,
    );
    unpad(&padded)
}

/// Keys protecting the local database. Field encryption uses `enc`; `index`
/// produces keyed, non-reversible lookup identifiers so that public keys do
/// not appear in plaintext columns.
pub struct StoreKeys {
    enc: Zeroizing<[u8; 32]>,
    index: Zeroizing<[u8; 32]>,
}

impl StoreKeys {
    pub fn derive(master: &[u8]) -> Result<Self, CryptoError> {
        if master.len() != 32 {
            return Err(CryptoError::InvalidKey);
        }
        let hk = hkdf::Hkdf::<Sha256>::new(Some(b"MISO-db-v1"), master);
        let mut enc = Zeroizing::new([0u8; 32]);
        let mut index = Zeroizing::new([0u8; 32]);
        hk.expand(b"field-encryption", enc.as_mut())
            .map_err(|_| CryptoError::InvalidKey)?;
        hk.expand(b"lookup-index", index.as_mut())
            .map_err(|_| CryptoError::InvalidKey)?;
        Ok(Self { enc, index })
    }

    pub fn seal(&self, aad: &[u8], plaintext: &[u8]) -> Vec<u8> {
        seal_xchacha(&self.enc, aad, plaintext)
    }

    pub fn open(&self, aad: &[u8], data: &[u8]) -> Result<Zeroizing<Vec<u8>>, CryptoError> {
        open_xchacha(&self.enc, aad, data)
    }

    pub fn index(&self, data: &[u8]) -> [u8; 16] {
        let mut mac = Hmac::<Sha256>::new_from_slice(self.index.as_ref()).expect("hmac key");
        mac.update(data);
        let tag = mac.finalize().into_bytes();
        let mut out = [0u8; 16];
        out.copy_from_slice(&tag[..16]);
        out
    }
}

/// XChaCha20-Poly1305 with a random nonce, output `nonce || ciphertext`.
pub fn seal_xchacha(key: &[u8; 32], aad: &[u8], plaintext: &[u8]) -> Vec<u8> {
    let cipher = XChaCha20Poly1305::new_from_slice(key).expect("32-byte key");
    let nonce_bytes = random_bytes::<NONCE_LEN>();
    let nonce = XNonce::try_from(&nonce_bytes[..]).expect("24-byte nonce");
    let ct = cipher
        .encrypt(
            &nonce,
            Payload {
                msg: plaintext,
                aad,
            },
        )
        .expect("xchacha20poly1305 encryption cannot fail for in-memory sizes");
    let mut out = Vec::with_capacity(NONCE_LEN + ct.len());
    out.extend_from_slice(&nonce_bytes);
    out.extend_from_slice(&ct);
    out
}

pub fn open_xchacha(
    key: &[u8; 32],
    aad: &[u8],
    data: &[u8],
) -> Result<Zeroizing<Vec<u8>>, CryptoError> {
    if data.len() < NONCE_LEN + 16 {
        return Err(CryptoError::Authentication);
    }
    let cipher = XChaCha20Poly1305::new_from_slice(key).map_err(|_| CryptoError::InvalidKey)?;
    let nonce = XNonce::try_from(&data[..NONCE_LEN]).map_err(|_| CryptoError::Authentication)?;
    cipher
        .decrypt(
            &nonce,
            Payload {
                msg: &data[NONCE_LEN..],
                aad,
            },
        )
        .map(Zeroizing::new)
        .map_err(|_| CryptoError::Authentication)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct KdfParams {
    pub m_cost_kib: u32,
    pub t_cost: u32,
    pub p_cost: u32,
}

impl KdfParams {
    pub const BACKUP: KdfParams = KdfParams {
        m_cost_kib: 64 * 1024,
        t_cost: 3,
        p_cost: 1,
    };

    /// Rejects parameters from untrusted files that would exhaust memory/CPU.
    pub fn is_sane(&self) -> bool {
        (8 * 1024..=256 * 1024).contains(&self.m_cost_kib)
            && (1..=10).contains(&self.t_cost)
            && (1..=4).contains(&self.p_cost)
    }
}

pub fn derive_backup_key(
    secret: &[u8],
    salt: &[u8; 16],
    params: KdfParams,
) -> Result<Zeroizing<[u8; 32]>, CryptoError> {
    let p = argon2::Params::new(params.m_cost_kib, params.t_cost, params.p_cost, Some(32))
        .map_err(|_| CryptoError::InvalidKey)?;
    let argon = argon2::Argon2::new(argon2::Algorithm::Argon2id, argon2::Version::V0x13, p);
    let mut out = Zeroizing::new([0u8; 32]);
    argon
        .hash_password_into(secret, salt, out.as_mut())
        .map_err(|_| CryptoError::InvalidKey)?;
    Ok(out)
}

const FINGERPRINT_ITERATIONS: usize = 5200;

/// 30 decimal digits identifying one party's identity keys.
pub fn fingerprint_digits(ed25519: &[u8; 32], curve25519: &[u8; 32]) -> String {
    let mut hash = Sha512::new()
        .chain_update(b"MISO-fingerprint-v1")
        .chain_update(ed25519)
        .chain_update(curve25519)
        .finalize();
    for _ in 0..FINGERPRINT_ITERATIONS {
        hash = Sha512::new()
            .chain_update(hash)
            .chain_update(ed25519)
            .chain_update(curve25519)
            .finalize();
    }
    let mut digits = String::with_capacity(30);
    for chunk in hash[..30].chunks(5) {
        let mut v = 0u64;
        for b in chunk {
            v = (v << 8) | u64::from(*b);
        }
        digits.push_str(&format!("{:05}", v % 100_000));
    }
    digits
}

/// 60-digit safety number for a pair of identities. Both parties compute the
/// same value regardless of who is "local".
pub fn safety_number(a: (&[u8; 32], &[u8; 32]), b: (&[u8; 32], &[u8; 32])) -> String {
    let fa = fingerprint_digits(a.0, a.1);
    let fb = fingerprint_digits(b.0, b.1);
    let (first, second) = if (a.0, a.1) <= (b.0, b.1) {
        (fa, fb)
    } else {
        (fb, fa)
    };
    format!("{first}{second}")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn envelope_roundtrip_and_wrong_recipient() {
        let (sk, pk) = generate_mailbox_key();
        let (other_sk, _) = generate_mailbox_key();
        assert_eq!(mailbox_public(&sk).unwrap(), pk);
        let sealed = seal_envelope(&pk, b"aad", b"hello").unwrap();
        assert_eq!(&**open_envelope(&sk, b"aad", &sealed).unwrap(), b"hello");
        assert!(open_envelope(&other_sk, b"aad", &sealed).is_none());
        assert!(open_envelope(&sk, b"other aad", &sealed).is_none());
    }

    #[test]
    fn envelope_tampering_is_detected() {
        let (sk, pk) = generate_mailbox_key();
        let sealed = seal_envelope(&pk, b"", b"payload").unwrap();
        for i in [0, 31, 32, sealed.len() / 2, sealed.len() - 1] {
            let mut t = sealed.clone();
            t[i] ^= 0x01;
            assert!(open_envelope(&sk, b"", &t).is_none(), "byte {i}");
        }
        assert!(open_envelope(&sk, b"", &sealed[..sealed.len() - 1]).is_none());
    }

    #[test]
    fn envelopes_are_padded_to_buckets() {
        let (_, pk) = generate_mailbox_key();
        let a = seal_envelope(&pk, b"", b"a").unwrap();
        let b = seal_envelope(&pk, b"", &[7u8; 400]).unwrap();
        assert_eq!(a.len(), b.len());
        assert!(seal_envelope(&pk, b"", &vec![0u8; MAX_ENVELOPE_PLAINTEXT]).is_ok());
        assert_eq!(
            seal_envelope(&pk, b"", &vec![0u8; MAX_ENVELOPE_PLAINTEXT + 1]),
            Err(CryptoError::TooLarge)
        );
    }

    #[test]
    fn store_fields_are_bound_to_their_aad() {
        let keys = StoreKeys::derive(&[9u8; 32]).unwrap();
        let ct = keys.seal(b"contact:1", b"secret");
        assert_eq!(&**keys.open(b"contact:1", &ct).unwrap(), b"secret");
        assert!(keys.open(b"contact:2", &ct).is_err());
        let other = StoreKeys::derive(&[8u8; 32]).unwrap();
        assert!(other.open(b"contact:1", &ct).is_err());
        assert!(StoreKeys::derive(&[1u8; 16]).is_err());
        // Random nonces: equal plaintexts give different ciphertexts.
        assert_ne!(ct, keys.seal(b"contact:1", b"secret"));
    }

    #[test]
    fn safety_numbers_are_symmetric_and_distinct() {
        let a = ([1u8; 32], [2u8; 32]);
        let b = ([3u8; 32], [4u8; 32]);
        let c = ([3u8; 32], [5u8; 32]);
        let ab = safety_number((&a.0, &a.1), (&b.0, &b.1));
        assert_eq!(ab, safety_number((&b.0, &b.1), (&a.0, &a.1)));
        assert_eq!(ab.len(), 60);
        assert!(ab.chars().all(|c| c.is_ascii_digit()));
        assert_ne!(ab, safety_number((&a.0, &a.1), (&c.0, &c.1)));
    }

    #[test]
    fn backup_kdf_is_deterministic_and_salted() {
        let p = KdfParams {
            m_cost_kib: 8 * 1024,
            t_cost: 1,
            p_cost: 1,
        };
        let k1 = derive_backup_key(b"secret", &[1; 16], p).unwrap();
        let k2 = derive_backup_key(b"secret", &[1; 16], p).unwrap();
        let k3 = derive_backup_key(b"secret", &[2; 16], p).unwrap();
        assert_eq!(*k1, *k2);
        assert_ne!(*k1, *k3);
        assert!(!KdfParams {
            m_cost_kib: 1 << 30,
            t_cost: 1,
            p_cost: 1
        }
        .is_sane());
    }
}
