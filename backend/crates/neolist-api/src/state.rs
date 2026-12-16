use std::collections::HashMap;
use std::net::IpAddr;
use std::path::PathBuf;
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
    /// Parses `NEOLIST_AUTH_MODE` strictly; unknown values fail closed.
    pub fn parse(value: Option<&str>) -> Result<Self, String> {
        match value.map(str::trim) {
            None | Some("") | Some("both") => Ok(AuthMode::Both),
            Some("local") => Ok(AuthMode::Local),
            Some("neoid") => Ok(AuthMode::NeoId),
            Some(other) => Err(format!(
                "invalid auth mode {other:?}; expected both, local or neoid"
            )),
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
    /// Bearer token that `/metrics` requires; without it the endpoint is disabled.
    pub metrics_token: Option<String>,
    /// Shared secret that unlocks the web admin panel; disabled when unset.
    pub admin_token: Option<String>,
    /// Optional directory with `es.md`/`en.md` help files; falls back to embedded copies.
    pub help_dir: Option<PathBuf>,
    /// Networks whose `X-Forwarded-For` header is trusted (the reverse proxy).
    pub trusted_proxies: TrustedProxies,
}

/// Allowlist of proxy networks (CIDR). Headers from any other peer are ignored.
#[derive(Debug, Clone, Default)]
pub struct TrustedProxies {
    networks: Vec<(IpAddr, u8)>,
}

impl TrustedProxies {
    pub fn parse(raw: &str) -> Result<Self, String> {
        let mut networks = Vec::new();
        for entry in raw.split(',').map(str::trim).filter(|e| !e.is_empty()) {
            let (address, prefix) = match entry.split_once('/') {
                Some((address, prefix)) => (
                    address,
                    Some(
                        prefix
                            .parse::<u8>()
                            .map_err(|_| format!("invalid proxy prefix in {entry}"))?,
                    ),
                ),
                None => (entry, None),
            };
            let ip: IpAddr = address
                .parse()
                .map_err(|_| format!("invalid trusted proxy network {entry}"))?;
            let max_prefix = if ip.is_ipv4() { 32 } else { 128 };
            let prefix = prefix.unwrap_or(max_prefix);
            if prefix > max_prefix {
                return Err(format!("invalid trusted proxy prefix in {entry}"));
            }
            networks.push((canonical_ip(ip), prefix));
        }
        Ok(Self { networks })
    }

    pub fn contains(&self, ip: IpAddr) -> bool {
        let ip = canonical_ip(ip);
        self.networks
            .iter()
            .any(|(network, prefix)| ip_in_network(ip, *network, *prefix))
    }
}

fn canonical_ip(ip: IpAddr) -> IpAddr {
    match ip {
        IpAddr::V6(v6) => {
            let segments = v6.segments();
            if segments[0..5] == [0, 0, 0, 0, 0] && segments[5] == 0xffff {
                IpAddr::V4(std::net::Ipv4Addr::new(
                    (segments[6] >> 8) as u8,
                    segments[6] as u8,
                    (segments[7] >> 8) as u8,
                    segments[7] as u8,
                ))
            } else {
                IpAddr::V6(v6)
            }
        }
        other => other,
    }
}

fn ip_in_network(ip: IpAddr, network: IpAddr, prefix: u8) -> bool {
    match (ip, network) {
        (IpAddr::V4(ip), IpAddr::V4(network)) => {
            let mask = if prefix == 0 {
                0u32
            } else {
                u32::MAX << (32 - prefix)
            };
            (u32::from(ip) & mask) == (u32::from(network) & mask)
        }
        (IpAddr::V6(ip), IpAddr::V6(network)) => {
            let mask = if prefix == 0 {
                0u128
            } else {
                u128::MAX << (128 - prefix)
            };
            (u128::from(ip) & mask) == (u128::from(network) & mask)
        }
        _ => false,
    }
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
    fn parses_trusted_proxy_networks() {
        use super::TrustedProxies;
        use std::net::IpAddr;

        let proxies =
            TrustedProxies::parse("172.19.0.0/16, 127.0.0.1, ::1/128").expect("trusted proxies");
        assert!(proxies.contains("172.19.4.9".parse::<IpAddr>().unwrap()));
        assert!(!proxies.contains("172.20.0.1".parse::<IpAddr>().unwrap()));
        assert!(proxies.contains("127.0.0.1".parse::<IpAddr>().unwrap()));
        assert!(proxies.contains("::1".parse::<IpAddr>().unwrap()));
        let mapped = TrustedProxies::parse("10.1.0.0/16").expect("mapped network");
        assert!(mapped.contains("::ffff:10.1.2.3".parse::<IpAddr>().unwrap()));
        assert!(TrustedProxies::parse("not-an-ip").is_err());
        assert!(TrustedProxies::parse("10.0.0.0/33").is_err());
    }

    #[test]
    fn parses_the_auth_mode() {
        assert_eq!(AuthMode::parse(Some("local")), Ok(AuthMode::Local));
        assert_eq!(AuthMode::parse(Some("neoid")), Ok(AuthMode::NeoId));
        assert_eq!(AuthMode::parse(Some(" both ")), Ok(AuthMode::Both));
        assert!(AuthMode::parse(Some("nonsense")).is_err());
        assert_eq!(AuthMode::parse(None), Ok(AuthMode::Both));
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
