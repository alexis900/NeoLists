use argon2::{
    password_hash::{PasswordHash, PasswordHasher, PasswordVerifier, SaltString},
    Argon2,
};
use chrono::{Duration, Utc};
use jsonwebtoken::{decode, encode, Algorithm, DecodingKey, EncodingKey, Header, Validation};
use neolist_domain::DomainError;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use thiserror::Error;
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
        let salt = SaltString::encode_b64(&salt_bytes)
            .map_err(|e| AuthError::Crypto(e.to_string()))?;
        Argon2::default()
            .hash_password(password.as_bytes(), &salt)
            .map(|hash| hash.to_string())
            .map_err(|e| AuthError::Crypto(e.to_string()))
    }

    pub fn verify_password(&self, password: &str, phc_hash: &str) -> Result<(), AuthError> {
        let parsed = PasswordHash::new(phc_hash)
            .map_err(|_| AuthError::InvalidCredentials)?;
        Argon2::default()
            .verify_password(password.as_bytes(), &parsed)
            .map_err(|_| AuthError::InvalidCredentials)
    }
}

pub fn validate_password_policy(password: &str) -> Result<(), AuthError> {
    if password.chars().count() < 8 || password.len() > 256 {
        return Err(AuthError::Validation(DomainError::Validation(
            "password must be between 8 and 256 characters".into(),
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
        let now = Utc::now();
        let exp = now + Duration::seconds(self.ttl_seconds);
        let claims = AccessClaims {
            sub: user_id,
            did: device_id,
            iss: self.issuer.clone(),
            iat: now.timestamp(),
            exp: exp.timestamp(),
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
