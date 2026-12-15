#![forbid(unsafe_code)]

use argon2::{
    password_hash::{PasswordHash, PasswordHasher, PasswordVerifier, SaltString},
    Argon2,
};
use jsonwebtoken::{decode, encode, Algorithm, DecodingKey, EncodingKey, Header, Validation};
use neolist_domain::DomainError;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use thiserror::Error;
use time::{Duration, OffsetDateTime};
use uuid::Uuid;

pub mod neoid;

pub use neoid::{NeoIdClient, NeoIdConfig, NeoIdError, NeoIdIdentity};

#[derive(Debug, Error)]
pub enum AuthError {
    #[error("invalid credentials")]
    InvalidCredentials,

    #[error("invalid or expired token")]
    InvalidToken,

    #[error("password hashing failure: {0}")]
    Crypto(String),

    #[error("validation error: {0}")]
    Validation(#[from] DomainError),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AuthProviderKind {
    LocalPassword,
    OidcNeoId,
}

impl AuthProviderKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::LocalPassword => "local_password",
            Self::OidcNeoId => "oidc_neoid",
        }
    }
}

/// Port separating credential verification from NeoList's user/workspace model.
/// Additional providers (such as optional NeoID OIDC in M3) implement this trait.
pub trait IdentityProvider: Send + Sync {
    fn kind(&self) -> AuthProviderKind;
}

#[derive(Debug, Clone, Default)]
pub struct LocalPasswordProvider;

impl IdentityProvider for LocalPasswordProvider {
    fn kind(&self) -> AuthProviderKind {
        AuthProviderKind::LocalPassword
    }
}

impl LocalPasswordProvider {
    pub fn hash_password(&self, password: &str) -> Result<String, AuthError> {
        validate_password_policy(password)?;
        let mut salt_bytes = [0u8; 16];
        rand::thread_rng().fill_bytes(&mut salt_bytes);
        let salt =
            SaltString::encode_b64(&salt_bytes).map_err(|e| AuthError::Crypto(e.to_string()))?;
        Argon2::default()
            .hash_password(password.as_bytes(), &salt)
            .map(|hash| hash.to_string())
            .map_err(|e| AuthError::Crypto(e.to_string()))
    }

    pub fn verify_password(&self, password: &str, phc_hash: &str) -> Result<(), AuthError> {
        let parsed = PasswordHash::new(phc_hash).map_err(|_| AuthError::InvalidCredentials)?;
        Argon2::default()
            .verify_password(password.as_bytes(), &parsed)
            .map_err(|_| AuthError::InvalidCredentials)
    }
}

/// Passwords that appear at the top of every leak list, rejected as-is.
const COMMON_PASSWORDS: &[&str] = &[
    "123456789012",
    "1234567890123",
    "password1234",
    "password12345",
    "qwertyuiop12",
    "qwerty123456",
    "iloveyou1234",
    "administrator",
    "letmein12345",
    "welcome12345",
    "contraseña123",
    "contrasena123",
    "000000000000",
    "111111111111",
    "abc123456789",
    "changeme1234",
    "neolist12345",
];

pub fn validate_password_policy(password: &str) -> Result<(), AuthError> {
    let length = password.chars().count();
    if length < 12 || password.len() > 256 {
        return Err(AuthError::Validation(DomainError::Validation(
            "password must be between 12 and 256 characters".into(),
        )));
    }
    let lowered = password.to_lowercase();
    if COMMON_PASSWORDS.contains(&lowered.as_str()) {
        return Err(AuthError::Validation(DomainError::Validation(
            "password is too common".into(),
        )));
    }
    let mut distinct = lowered.chars().collect::<Vec<_>>();
    distinct.sort_unstable();
    distinct.dedup();
    if distinct.len() < 4 {
        return Err(AuthError::Validation(DomainError::Validation(
            "password must not repeat the same few characters".into(),
        )));
    }
    Ok(())
}

/// Rejects a password built from the account's own email or display name.
pub fn validate_password_against_identity(
    password: &str,
    email: &str,
    display_name: &str,
) -> Result<(), AuthError> {
    let lowered = password.to_lowercase();
    let local_part = email.split('@').next().unwrap_or_default().to_lowercase();
    let name = display_name.trim().to_lowercase();
    let mentions_identity = (local_part.len() >= 4 && lowered.contains(&local_part))
        || (name.len() >= 4 && lowered.contains(&name));
    if mentions_identity {
        return Err(AuthError::Validation(DomainError::Validation(
            "password must not contain your name or email".into(),
        )));
    }
    Ok(())
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AccessClaims {
    pub sub: Uuid,
    pub did: Uuid,
    pub iss: String,
    pub iat: i64,
    pub exp: i64,
}

#[derive(Clone)]
pub struct JwtService {
    issuer: String,
    ttl_seconds: i64,
    encoding: EncodingKey,
    decoding: DecodingKey,
}

impl JwtService {
    pub fn new(secret: &str, issuer: String, ttl_seconds: i64) -> Self {
        Self {
            issuer,
            ttl_seconds,
            encoding: EncodingKey::from_secret(secret.as_bytes()),
            decoding: DecodingKey::from_secret(secret.as_bytes()),
        }
    }

    pub fn ttl_seconds(&self) -> i64 {
        self.ttl_seconds
    }

    pub fn issue_access_token(&self, user_id: Uuid, device_id: Uuid) -> Result<String, AuthError> {
        let now = OffsetDateTime::now_utc();
        let exp = now + Duration::seconds(self.ttl_seconds);
        let claims = AccessClaims {
            sub: user_id,
            did: device_id,
            iss: self.issuer.clone(),
            iat: now.unix_timestamp(),
            exp: exp.unix_timestamp(),
        };
        encode(&Header::new(Algorithm::HS256), &claims, &self.encoding)
            .map_err(|e| AuthError::Crypto(e.to_string()))
    }

    pub fn verify_access_token(&self, token: &str) -> Result<AccessClaims, AuthError> {
        let mut validation = Validation::new(Algorithm::HS256);
        validation.set_issuer(&[self.issuer.as_str()]);
        decode::<AccessClaims>(token, &self.decoding, &validation)
            .map(|data| data.claims)
            .map_err(|_| AuthError::InvalidToken)
    }
}

pub fn generate_opaque_token(prefix: &str) -> String {
    let mut bytes = [0u8; 32];
    rand::thread_rng().fill_bytes(&mut bytes);
    format!("{prefix}{}", hex::encode(bytes))
}

pub fn sha256_hex(raw: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(raw.as_bytes());
    hex::encode(hasher.finalize())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn password_policy_rejects_weak_passwords() {
        assert!(validate_password_policy("short-pass1").is_err());
        assert!(validate_password_policy("password1234").is_err());
        assert!(validate_password_policy("aaaaaaaaaaaa").is_err());
        assert!(validate_password_policy("correct-horse-battery").is_ok());
    }

    #[test]
    fn password_policy_rejects_the_account_identity() {
        assert!(
            validate_password_against_identity("alexandermp-2026", "alex@example.com", "Alex")
                .is_err()
        );
        assert!(validate_password_against_identity(
            "correct-horse-battery",
            "alex@example.com",
            "Alex"
        )
        .is_ok());
    }

    #[test]
    fn argon2id_round_trip() {
        let provider = LocalPasswordProvider;
        let hash = provider.hash_password("correct-horse-battery").unwrap();
        assert!(provider
            .verify_password("correct-horse-battery", &hash)
            .is_ok());
        assert!(provider.verify_password("wrong-password", &hash).is_err());
    }

    #[test]
    fn jwt_sign_and_verify() {
        let svc = JwtService::new("test-secret-key-32-bytes-minimum!", "neolist".into(), 900);
        let uid = Uuid::now_v7();
        let did = Uuid::now_v7();
        let token = svc.issue_access_token(uid, did).unwrap();
        let claims = svc.verify_access_token(&token).unwrap();
        assert_eq!(claims.sub, uid);
        assert_eq!(claims.did, did);
    }

    #[test]
    fn opaque_token_hashing_is_deterministic() {
        let tok = generate_opaque_token("nlt_rt_");
        assert!(tok.starts_with("nlt_rt_"));
        assert_eq!(sha256_hex(&tok), sha256_hex(&tok));
    }
}
