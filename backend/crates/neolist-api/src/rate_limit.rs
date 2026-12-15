use std::collections::HashMap;
use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{Duration, Instant};

use axum::{
    extract::{ConnectInfo, Request, State},
    http::{header, HeaderValue, Method, StatusCode},
    middleware::Next,
    response::{IntoResponse, Response},
    Json,
};
use neolist_auth::sha256_hex;
use serde_json::json;

use crate::state::{AppState, TrustedProxies};

/// Entry older than this is dropped before it is checked again.
const IDLE_TTL: Duration = Duration::from_secs(600);
/// Above this many tracked keys the map is pruned on the next check.
const MAX_TRACKED_KEYS: usize = 4096;

#[derive(Debug, Clone, Copy)]
pub(crate) struct Budget {
    requests: f64,
    window: Duration,
}

/// Token buckets kept in memory; the deployment is a single process, so a
/// shared store would only add a failure point.
#[derive(Clone, Default)]
pub struct RateLimiter {
    buckets: Arc<Mutex<HashMap<String, Bucket>>>,
}

struct Bucket {
    tokens: f64,
    refilled_at: Instant,
}

impl RateLimiter {
    fn lock(&self) -> MutexGuard<'_, HashMap<String, Bucket>> {
        self.buckets
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    /// Spends one token, or returns the seconds the caller should wait.
    pub(crate) fn check(&self, key: &str, budget: Budget) -> Result<(), u64> {
        let now = Instant::now();
        let mut buckets = self.lock();
        if buckets.len() >= MAX_TRACKED_KEYS {
            buckets.retain(|_, bucket| now.duration_since(bucket.refilled_at) < IDLE_TTL);
            // Hard bound: a flood of unique keys must not grow memory without limit.
            if buckets.len() >= MAX_TRACKED_KEYS {
                buckets.clear();
            }
        }

        let bucket = buckets.entry(key.to_string()).or_insert(Bucket {
            tokens: budget.requests,
            refilled_at: now,
        });
        let elapsed = now.duration_since(bucket.refilled_at).as_secs_f64();
        let window = budget.window.as_secs_f64();
        bucket.tokens = (bucket.tokens + elapsed / window * budget.requests).min(budget.requests);
        bucket.refilled_at = now;

        if bucket.tokens < 1.0 {
            let wait = ((1.0 - bucket.tokens) * window / budget.requests).ceil() as u64;
            return Err(wait.max(1));
        }
        bucket.tokens -= 1.0;
        Ok(())
    }
}

/// Rejects bursts on the endpoints that cost a password check, a NeoID exchange
/// or a batch write. Only authenticated batch writes are counted per token; the
/// unauthenticated endpoints are always counted per verified client IP so a
/// forged `Authorization` header cannot evade the limit.
pub async fn guard(State(state): State<AppState>, mut request: Request, next: Next) -> Response {
    let peer = request
        .extensions()
        .get::<ConnectInfo<SocketAddr>>()
        .map(|info| info.0.ip());
    let client = client_ip(&request, peer, &state.config.trusted_proxies);

    // Downstream handlers (audit, etc.) read the verified address from this
    // single normalized header instead of trusting the raw request value.
    request.headers_mut().remove("x-real-ip");
    if let Ok(value) = HeaderValue::from_str(&client) {
        request.headers_mut().insert("x-forwarded-for", value);
    } else {
        request.headers_mut().remove("x-forwarded-for");
    }

    let path = request.uri().path().to_string();
    let Some(budget) = budget(request.method(), &path) else {
        return next.run(request).await;
    };

    let scope = format!("{path}:{}", request.method().as_str());
    let key = if bearer_scoped(&path) {
        match bearer_token(&request) {
            Some(token) => format!("token:{}:{scope}", sha256_hex(&token)),
            None => format!("ip:{client}:{scope}"),
        }
    } else {
        format!("ip:{client}:{scope}")
    };

    match state.rate_limiter.check(&key, budget) {
        Ok(()) => next.run(request).await,
        Err(retry_after) => {
            state.metrics.record_rate_limited();
            too_many_requests(retry_after)
        }
    }
}

/// Only endpoints authenticated with a bearer token may use it as the bucket
/// identity; everything else (login, register, refresh, invitations, admin
/// login) stays keyed by client IP.
fn bearer_scoped(path: &str) -> bool {
    path.starts_with("/v1/")
        && !matches!(
            path,
            "/v1/auth/login"
                | "/v1/auth/register"
                | "/v1/auth/refresh"
                | "/v1/auth/neoid/exchange"
                | "/v1/invitations/accept"
        )
}

fn too_many_requests(retry_after: u64) -> Response {
    let retry_after = HeaderValue::from_str(&retry_after.to_string())
        .unwrap_or_else(|_| HeaderValue::from_static("60"));
    (
        StatusCode::TOO_MANY_REQUESTS,
        [(header::RETRY_AFTER, retry_after)],
        Json(json!({
            "error": {
                "code": "RATE_LIMITED",
                "message": "too many requests; retry later"
            }
        })),
    )
        .into_response()
}

fn budget(method: &Method, path: &str) -> Option<Budget> {
    let (requests, seconds) = match (method, path) {
        (&Method::POST, "/v1/auth/login")
        | (&Method::POST, "/v1/auth/register")
        | (&Method::POST, "/admin/api/login")
        | (&Method::POST, "/v1/auth/neoid/exchange") => (10.0, 60),
        (&Method::POST, "/v1/auth/refresh") => (30.0, 60),
        (&Method::POST, "/v1/invitations/accept") => (10.0, 60),
        (&Method::POST, "/v1/sync/push") => (300.0, 60),
        (&Method::GET, "/v1/sync/pull") => (300.0, 60),
        (&Method::GET, "/v1/sync/events") => (30.0, 60),
        (&Method::GET, "/v1/auth/avatar") => (120.0, 60),
        (&Method::GET, "/readyz") => (120.0, 60),
        (&Method::POST, path)
            if path.starts_with("/v1/workspaces/") && path.ends_with("/invitations") =>
        {
            (30.0, 60)
        }
        (&Method::GET, path)
            if path.starts_with("/v1/workspaces/") && path.ends_with("/avatar") =>
        {
            (120.0, 60)
        }
        _ => return None,
    };
    Some(Budget {
        requests,
        window: Duration::from_secs(seconds),
    })
}

fn bearer_token(request: &Request) -> Option<String> {
    request
        .headers()
        .get(header::AUTHORIZATION)?
        .to_str()
        .ok()?
        .strip_prefix("Bearer ")
        .map(str::to_string)
}

/// First hop of `X-Forwarded-For`, which Caddy sets with the real client.
pub(crate) fn forwarded_ip(headers: &axum::http::HeaderMap) -> Option<String> {
    headers
        .get("x-forwarded-for")
        .and_then(|value| value.to_str().ok())
        .and_then(|value| value.split(',').next())
        .map(str::trim)
        .and_then(|value| value.parse::<IpAddr>().ok())
        .map(|ip| canonical_ip(ip).to_string())
}

pub(crate) fn canonical_ip(ip: IpAddr) -> IpAddr {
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

/// Uses the socket peer unless it is a configured reverse proxy, in which case
/// the first valid `X-Forwarded-For` hop is accepted. Without a peer address
/// (unit tests) the value is deliberately opaque.
fn client_ip(request: &Request, peer: Option<IpAddr>, trusted: &TrustedProxies) -> String {
    let Some(peer) = peer else {
        return "unknown".to_string();
    };
    let peer = canonical_ip(peer);
    if trusted.contains(peer) {
        if let Some(forwarded) = forwarded_ip(request.headers()) {
            return forwarded;
        }
    }
    peer.to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn budget_one_per(window_ms: u64) -> Budget {
        Budget {
            requests: 1.0,
            window: Duration::from_millis(window_ms),
        }
    }

    #[test]
    fn allows_the_budget_then_blocks() {
        let limiter = RateLimiter::default();
        let budget = Budget {
            requests: 2.0,
            window: Duration::from_secs(60),
        };

        assert!(limiter.check("ip:1", budget).is_ok());
        assert!(limiter.check("ip:1", budget).is_ok());
        let wait = limiter.check("ip:1", budget).expect_err("blocked");
        assert!((1..=60).contains(&wait), "unexpected wait: {wait}");
    }

    #[test]
    fn tracks_each_key_separately() {
        let limiter = RateLimiter::default();
        let budget = budget_one_per(60_000);

        assert!(limiter.check("ip:1", budget).is_ok());
        assert!(limiter.check("ip:2", budget).is_ok());
        assert!(limiter.check("ip:1", budget).is_err());
    }

    #[test]
    fn refills_after_the_window() {
        let limiter = RateLimiter::default();
        let budget = budget_one_per(40);

        assert!(limiter.check("ip:1", budget).is_ok());
        assert!(limiter.check("ip:1", budget).is_err());
        std::thread::sleep(Duration::from_millis(60));
        assert!(limiter.check("ip:1", budget).is_ok());
    }

    #[test]
    fn limits_only_the_expensive_routes() {
        assert!(budget(&Method::POST, "/v1/auth/neoid/exchange").is_some());
        assert!(budget(&Method::POST, "/v1/sync/push").is_some());
        assert!(budget(&Method::GET, "/v1/sync/pull").is_some());
        assert!(budget(&Method::GET, "/v1/auth/avatar").is_some());
        assert!(budget(&Method::GET, "/v1/sync/events").is_some());
        assert!(budget(&Method::POST, "/v1/workspaces/1/invitations").is_some());
        assert!(budget(&Method::GET, "/healthz").is_none());
        assert!(budget(&Method::GET, "/v1/meta").is_none());
    }
}

#[cfg(test)]
mod policy_tests {
    use super::bearer_scoped;

    #[test]
    fn only_authenticated_v1_routes_use_the_bearer_bucket() {
        assert!(bearer_scoped("/v1/sync/push"));
        assert!(bearer_scoped("/v1/sync/pull"));
        assert!(bearer_scoped("/v1/workspaces/1/invitations"));
        assert!(!bearer_scoped("/v1/auth/login"));
        assert!(!bearer_scoped("/v1/auth/refresh"));
        assert!(!bearer_scoped("/v1/auth/neoid/exchange"));
        assert!(!bearer_scoped("/v1/invitations/accept"));
        assert!(!bearer_scoped("/admin/api/login"));
    }
}
