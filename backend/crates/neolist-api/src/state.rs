use std::collections::HashMap;
use std::sync::Arc;
use std::sync::Mutex;
use std::time::Instant;

use neolist_auth::{JwtService, LocalPasswordProvider, NeoIdClient};
use sqlx::PgPool;
use uuid::Uuid;

use crate::avatars::AvatarCache;
use crate::mail::MailGateway;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RegistrationMode {
    Open,
    InviteOnly,
}

/// Which credentials the server accepts. NeoList always issues its own tokens;
/// this only decides how a user proves who they are.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum AuthMode {
    #[default]
    Both,
    Local,
    NeoId,
}

impl AuthMode {
    /// Parses `NEOLIST_AUTH_MODE`; anything unknown keeps the permissive default.
    pub fn parse(value: Option<&str>) -> Self {
        match value.map(str::trim) {
            Some("local") => AuthMode::Local,
            Some("neoid") => AuthMode::NeoId,
            _ => AuthMode::Both,
        }
    }

    pub fn local_password_enabled(self) -> bool {
        matches!(self, AuthMode::Both | AuthMode::Local)
    }

    pub fn neoid_enabled(self) -> bool {
        matches!(self, AuthMode::Both | AuthMode::NeoId)
    }
}

#[derive(Debug, Clone)]
pub struct ApiConfig {
    pub registration_mode: RegistrationMode,
    pub auth_mode: AuthMode,
    pub refresh_token_ttl_days: i64,
    pub max_sync_batch_size: usize,
    /// Bearer token that `/metrics` requires; scraper-only deployments leave it empty.
    pub metrics_token: Option<String>,
    /// Shared secret that unlocks the web admin panel; disabled when unset.
    pub admin_token: Option<String>,
}

#[derive(Clone)]
pub struct AppState {
    pub pool: PgPool,
    pub jwt: JwtService,
    pub password_provider: LocalPasswordProvider,
    pub config: ApiConfig,
    pub neoid: Option<Arc<NeoIdClient>>,
    pub mail_gateway: Option<Arc<MailGateway>>,
    /// Pictures proxied from NeoID, cached for a few minutes.
    pub avatars: AvatarCache,
    /// Token buckets for the endpoints that cost a password, NeoID or a batch.
    pub rate_limiter: crate::rate_limit::RateLimiter,
    /// Request and domain counters exposed at `/metrics`.
    pub metrics: crate::metrics::Metrics,
    /// Notifies connected clients that a workspace changed.
    pub sync_events: tokio::sync::broadcast::Sender<SyncEvent>,
    /// Short-lived admin web sessions kept in memory.
    pub admin_sessions: AdminSessions,
}

/// In-memory admin sessions; a restart signs every browser out.
#[derive(Clone, Default)]
pub struct AdminSessions {
    sessions: Arc<Mutex<HashMap<String, Instant>>>,
}

impl AdminSessions {
    pub fn issue(&self, token: String, expires_at: Instant) {
        let mut sessions = self
            .sessions
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        let now = Instant::now();
        sessions.retain(|_, expiry| *expiry > now);
        sessions.insert(token, expires_at);
    }

    pub fn valid(&self, token: &str) -> bool {
        let now = Instant::now();
        let mut sessions = self
            .sessions
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        match sessions.get(token) {
            Some(expiry) if *expiry > now => true,
            Some(_) => {
                sessions.remove(token);
                false
            }
            None => false,
        }
    }

    pub fn revoke(&self, token: &str) {
        let mut sessions = self
            .sessions
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        sessions.remove(token);
    }
}

#[derive(Debug, Clone)]
pub struct SyncEvent {
    pub workspace_id: Uuid,
}

#[cfg(test)]
mod tests {
    use super::AuthMode;

    #[test]
    fn parses_the_auth_mode() {
        assert_eq!(AuthMode::parse(Some("local")), AuthMode::Local);
        assert_eq!(AuthMode::parse(Some("neoid")), AuthMode::NeoId);
        assert_eq!(AuthMode::parse(Some(" both ")), AuthMode::Both);
        assert_eq!(AuthMode::parse(Some("nonsense")), AuthMode::Both);
        assert_eq!(AuthMode::parse(None), AuthMode::Both);
    }

    #[test]
    fn neoid_mode_hides_the_password_path() {
        assert!(!AuthMode::NeoId.local_password_enabled());
        assert!(AuthMode::NeoId.neoid_enabled());
        assert!(AuthMode::Local.local_password_enabled());
        assert!(!AuthMode::Local.neoid_enabled());
        assert!(AuthMode::Both.local_password_enabled());
        assert!(AuthMode::Both.neoid_enabled());
    }
}
