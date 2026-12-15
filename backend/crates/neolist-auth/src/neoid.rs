use std::sync::Arc;
use std::time::{Duration, Instant};

use jsonwebtoken::jwk::JwkSet;
use jsonwebtoken::{decode, decode_header, Algorithm, DecodingKey, Validation};
use serde::Deserialize;
use thiserror::Error;
use tokio::sync::Mutex;

#[derive(Debug, Clone)]
pub struct NeoIdConfig {
    pub issuer: String,
    pub client_id: String,
    pub redirect_uri: String,
    pub scopes: String,
    pub insecure_tls: bool,
    /// Extra PEM root certificate for self-hosted issuers.
    pub ca_cert_pem: Option<Vec<u8>>,
}

#[derive(Debug, Error)]
pub enum NeoIdError {
    #[error("NeoID configuration is invalid")]
    InvalidConfiguration,
    #[error("NeoID is temporarily unavailable: {0}")]
    Upstream(String),
    #[error("NeoID does not have this resource")]
    NotFound,
    #[error("invalid NeoID token: {0}")]
    InvalidToken(String),
    #[error("NeoID nonce does not match")]
    InvalidNonce,
}

#[derive(Debug, Clone)]
pub struct NeoIdIdentity {
    pub subject: String,
    pub email: Option<String>,
    pub email_verified: bool,
    pub display_name: Option<String>,
    pub picture: Option<String>,
    pub id_token: String,
}

#[derive(Debug, Deserialize)]
struct TokenResponse {
    id_token: String,
}

#[derive(Debug, Deserialize)]
struct IdClaims {
    sub: String,
    #[serde(default)]
    email: Option<String>,
    #[serde(default)]
    email_verified: bool,
    #[serde(default)]
    name: Option<String>,
    #[serde(default)]
    preferred_username: Option<String>,
    #[serde(default)]
    picture: Option<String>,
    #[serde(default)]
    nonce: Option<String>,
}

#[derive(Clone)]
pub struct NeoIdClient {
    config: NeoIdConfig,
    http: reqwest::Client,
    jwks: Arc<Mutex<Option<(Instant, JwkSet)>>>,
}

impl NeoIdClient {
    pub fn new(config: NeoIdConfig) -> Result<Self, NeoIdError> {
        if config.issuer.trim().is_empty()
            || config.client_id.trim().is_empty()
            || config.redirect_uri.trim().is_empty()
        {
            return Err(NeoIdError::InvalidConfiguration);
        }
        let issuer = reqwest::Url::parse(config.issuer.trim())
            .map_err(|_| NeoIdError::InvalidConfiguration)?;
        if !matches!(issuer.scheme(), "http" | "https") || issuer.host_str().is_none() {
            return Err(NeoIdError::InvalidConfiguration);
        }
        let redirect = reqwest::Url::parse(config.redirect_uri.trim())
            .map_err(|_| NeoIdError::InvalidConfiguration)?;
        if !matches!(redirect.scheme(), "http" | "https") || redirect.host_str().is_none() {
            return Err(NeoIdError::InvalidConfiguration);
        }

        let mut builder = reqwest::Client::builder()
            .timeout(Duration::from_secs(15))
            .redirect(reqwest::redirect::Policy::none());
        if config.insecure_tls {
            builder = builder.danger_accept_invalid_certs(true);
        }
        if let Some(pem) = config.ca_cert_pem.as_ref() {
            let certificate = reqwest::Certificate::from_pem(pem)
                .map_err(|e| NeoIdError::Upstream(e.to_string()))?;
            builder = builder.add_root_certificate(certificate);
        }
        let http = builder
            .build()
            .map_err(|e| NeoIdError::Upstream(e.to_string()))?;

        Ok(Self {
            config,
            http,
            jwks: Arc::new(Mutex::new(None)),
        })
    }

    pub fn config(&self) -> &NeoIdConfig {
        &self.config
    }

    fn endpoint(&self, path: &str) -> String {
        format!("{}{}", self.config.issuer.trim_end_matches('/'), path)
    }

    /// Downloads a profile image from the configured issuer.
    ///
    /// Only URLs under the issuer origin are accepted, so a stored value cannot
    /// turn the endpoint into an SSRF proxy.
    pub async fn fetch_avatar(&self, url: &str) -> Result<(String, Vec<u8>), NeoIdError> {
        let base = reqwest::Url::parse(self.config.issuer.trim())
            .map_err(|_| NeoIdError::InvalidConfiguration)?;
        let target = reqwest::Url::parse(url)
            .map_err(|_| NeoIdError::InvalidToken("avatar url is invalid".into()))?;
        let same_origin = target.scheme() == base.scheme()
            && target.host_str() == base.host_str()
            && target.port_or_known_default() == base.port_or_known_default()
            && target.username().is_empty()
            && target.password().is_none();
        let base_path = base.path().trim_end_matches('/');
        let inside_path = base_path.is_empty()
            || target.path() == base_path
            || target
                .path()
                .strip_prefix(base_path)
                .is_some_and(|rest| rest.starts_with('/'));
        if !same_origin || !inside_path {
            return Err(NeoIdError::InvalidToken(
                "avatar url is outside the issuer".into(),
            ));
        }
        let response = self
            .http
            .get(target)
            .send()
            .await
            .map_err(|e| NeoIdError::Upstream(e.to_string()))?;
        // NeoID rotates the avatar token whenever the picture changes and drops
        // the previous file, so a 404 means the caller holds a stale URL.
        if response.status() == reqwest::StatusCode::NOT_FOUND {
            return Err(NeoIdError::NotFound);
        }
        if !response.status().is_success() {
            return Err(NeoIdError::Upstream(format!(
                "avatar endpoint returned {}",
                response.status()
            )));
        }
        let content_type = response
            .headers()
            .get(reqwest::header::CONTENT_TYPE)
            .and_then(|value| value.to_str().ok())
            .unwrap_or("application/octet-stream")
            .split(';')
            .next()
            .unwrap_or_default()
            .trim()
            .to_ascii_lowercase();
        if !matches!(
            content_type.as_str(),
            "image/png" | "image/jpeg" | "image/webp" | "image/gif"
        ) {
            return Err(NeoIdError::Upstream(
                "avatar is not a supported image".into(),
            ));
        }
        let bytes = read_limited(response, MAX_AVATAR_BYTES).await?;
        if !image_magic_matches(&content_type, &bytes) {
            return Err(NeoIdError::Upstream(
                "avatar bytes do not match its content type".into(),
            ));
        }
        Ok((content_type, bytes))
    }

    pub async fn exchange_code(
        &self,
        code: &str,
        code_verifier: &str,
        nonce: &str,
    ) -> Result<NeoIdIdentity, NeoIdError> {
        if code.trim().is_empty() || code_verifier.trim().is_empty() || nonce.trim().is_empty() {
            return Err(NeoIdError::InvalidToken("missing code or verifier".into()));
        }

        let response = self
            .http
            .post(self.endpoint("/oauth2/token"))
            .form(&[
                ("grant_type", "authorization_code"),
                ("code", code),
                ("redirect_uri", self.config.redirect_uri.as_str()),
                ("client_id", self.config.client_id.as_str()),
                ("code_verifier", code_verifier),
            ])
            .send()
            .await
            .map_err(|e| NeoIdError::Upstream(e.to_string()))?;

        if !response.status().is_success() {
            let status = response.status();
            let body = match read_limited(response, MAX_TOKEN_ERROR_BYTES).await {
                Ok(bytes) => String::from_utf8_lossy(&bytes).into_owned(),
                Err(_) => String::new(),
            };
            return Err(NeoIdError::Upstream(format!(
                "token endpoint returned {status}: {}",
                truncate(&body, 300)
            )));
        }

        let body = read_limited(response, MAX_TOKEN_RESPONSE_BYTES).await?;
        let tokens: TokenResponse = serde_json::from_slice(&body)
            .map_err(|e| NeoIdError::Upstream(format!("invalid token response: {e}")))?;

        let header =
            decode_header(&tokens.id_token).map_err(|e| NeoIdError::InvalidToken(e.to_string()))?;
        let jwks = self.jwks().await?;
        let jwk = header
            .kid
            .as_deref()
            .and_then(|kid| {
                jwks.keys
                    .iter()
                    .find(|key| key.common.key_id.as_deref() == Some(kid))
            })
            .or_else(|| jwks.keys.iter().find(|key| key.common.key_id.is_none()))
            .or_else(|| jwks.keys.first())
            .ok_or_else(|| NeoIdError::InvalidToken("no signing key".into()))?;

        let decoding =
            DecodingKey::from_jwk(jwk).map_err(|e| NeoIdError::InvalidToken(e.to_string()))?;
        let mut validation = Validation::new(Algorithm::RS256);
        validation.set_issuer(&[self.config.issuer.as_str()]);
        validation.set_audience(&[self.config.client_id.as_str()]);
        validation.leeway = 30;

        let data = decode::<IdClaims>(&tokens.id_token, &decoding, &validation)
            .map_err(|e| NeoIdError::InvalidToken(e.to_string()))?;
        let claims = data.claims;

        if claims.nonce.as_deref() != Some(nonce) {
            return Err(NeoIdError::InvalidNonce);
        }

        let display_name = claims
            .name
            .or(claims.preferred_username)
            .or_else(|| claims.email.clone());

        Ok(NeoIdIdentity {
            subject: claims.sub,
            email: claims.email,
            email_verified: claims.email_verified,
            display_name,
            picture: claims.picture,
            id_token: tokens.id_token,
        })
    }

    /// Ends the upstream NeoID session bound to the id_token.
    pub async fn logout(&self, id_token: &str) -> Result<(), NeoIdError> {
        let response = self
            .http
            .get(self.endpoint("/oauth2/logout"))
            .query(&[("id_token_hint", id_token)])
            .send()
            .await
            .map_err(|e| NeoIdError::Upstream(e.to_string()))?;
        if response.status().is_success() || response.status().is_redirection() {
            Ok(())
        } else {
            Err(NeoIdError::Upstream(format!(
                "logout endpoint returned {}",
                response.status()
            )))
        }
    }

    async fn jwks(&self) -> Result<JwkSet, NeoIdError> {
        let mut cached = self.jwks.lock().await;
        if let Some((fetched_at, keys)) = cached.as_ref() {
            if fetched_at.elapsed() < Duration::from_secs(300) {
                return Ok(keys.clone());
            }
        }

        let response = self
            .http
            .get(self.endpoint("/.well-known/jwks.json"))
            .send()
            .await
            .map_err(|e| NeoIdError::Upstream(e.to_string()))?;
        if !response.status().is_success() {
            return Err(NeoIdError::Upstream(format!(
                "JWKS endpoint returned {}",
                response.status()
            )));
        }
        let body = read_limited(response, MAX_JWKS_BYTES).await?;
        let keys: JwkSet = serde_json::from_slice(&body)
            .map_err(|e| NeoIdError::Upstream(format!("invalid JWKS response: {e}")))?;
        *cached = Some((Instant::now(), keys.clone()));
        Ok(keys)
    }
}

const MAX_AVATAR_BYTES: usize = 2 * 1024 * 1024;
const MAX_JWKS_BYTES: usize = 1024 * 1024;
const MAX_TOKEN_RESPONSE_BYTES: usize = 64 * 1024;
const MAX_TOKEN_ERROR_BYTES: usize = 8 * 1024;

fn image_magic_matches(content_type: &str, bytes: &[u8]) -> bool {
    match content_type {
        "image/png" => bytes.starts_with(&[0x89, b'P', b'N', b'G', 0x0d, 0x0a, 0x1a, 0x0a]),
        "image/jpeg" => bytes.starts_with(&[0xff, 0xd8, 0xff]),
        "image/gif" => bytes.starts_with(b"GIF87a") || bytes.starts_with(b"GIF89a"),
        "image/webp" => bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP",
        _ => false,
    }
}

async fn read_limited(mut response: reqwest::Response, max: usize) -> Result<Vec<u8>, NeoIdError> {
    if let Some(length) = response.content_length() {
        if length > max as u64 {
            return Err(NeoIdError::Upstream("response is too large".into()));
        }
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = response
        .chunk()
        .await
        .map_err(|e| NeoIdError::Upstream(e.to_string()))?
    {
        if bytes.len().saturating_add(chunk.len()) > max {
            return Err(NeoIdError::Upstream("response is too large".into()));
        }
        bytes.extend_from_slice(&chunk);
    }
    Ok(bytes)
}

fn truncate(value: &str, max: usize) -> String {
    value.chars().take(max).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn client() -> NeoIdClient {
        NeoIdClient::new(NeoIdConfig {
            issuer: "https://id.example".into(),
            client_id: "neolist".into(),
            redirect_uri: "http://127.0.0.1:53682/callback".into(),
            scopes: "openid profile email".into(),
            insecure_tls: false,
            ca_cert_pem: None,
        })
        .expect("client")
    }

    #[tokio::test]
    async fn avatar_urls_must_share_the_issuer_origin() {
        let client = client();
        for url in [
            "https://id.example.evil.test/a.png",
            "https://id.example@evil.test/a.png",
            "http://id.example/a.png",
            "https://id.example:8443/a.png",
            "https://evil.test/a.png",
        ] {
            let result = client.fetch_avatar(url).await;
            assert!(
                matches!(result, Err(NeoIdError::InvalidToken(_))),
                "{url} was not rejected"
            );
        }
    }
}
