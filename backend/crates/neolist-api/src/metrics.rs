//! Prometheus metrics without a client dependency.
//!
//! The registry is a mutex over maps: the deployment handles a household, so a
//! lock per request costs less than pulling a crate in for it. Database gauges
//! are computed when `/metrics` is scraped.

use std::collections::HashMap;
use std::fmt::Write as _;
use std::sync::{Mutex, MutexGuard};
use std::time::Duration;

use axum::{
    extract::{MatchedPath, Request, State},
    http::{header, HeaderMap, HeaderValue, StatusCode},
    middleware::Next,
    response::{IntoResponse, Response},
};
use neolist_auth::sha256_hex;
use sqlx::PgPool;

use crate::state::AppState;

#[derive(Default)]
struct Inner {
    http: HashMap<(String, String, u16), HttpStats>,
    push: HashMap<String, u64>,
    avatar: HashMap<&'static str, u64>,
    compaction_runs: u64,
    tombstones_purged: u64,
    rate_limited: u64,
}

#[derive(Default, Clone, Copy)]
struct HttpStats {
    requests: u64,
    duration: Duration,
}

/// Registry shared by the middleware, the domain code and the scrape handler.
#[derive(Default, Clone)]
pub struct Metrics {
    inner: std::sync::Arc<Mutex<Inner>>,
}

impl Metrics {
    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.inner
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    fn record_http(&self, method: &str, route: &str, status: u16, elapsed: Duration) {
        let mut inner = self.lock();
        let entry = inner
            .http
            .entry((method.to_string(), route.to_string(), status))
            .or_default();
        entry.requests += 1;
        entry.duration += elapsed;
    }

    /// `applied`, `conflict_resolved` or `rejected`.
    pub fn record_push(&self, status: &str) {
        *self.lock().push.entry(status.to_string()).or_insert(0) += 1;
    }

    pub fn record_avatar_cache(&self, hit: bool) {
        *self
            .lock()
            .avatar
            .entry(if hit { "hit" } else { "miss" })
            .or_insert(0) += 1;
    }

    pub fn record_rate_limited(&self) {
        self.lock().rate_limited += 1;
    }

    pub fn record_compaction(&self, purged: u64) {
        let mut inner = self.lock();
        inner.compaction_runs += 1;
        inner.tombstones_purged += purged;
    }

    /// Prometheus text exposition, gauges included.
    pub async fn render(&self, pool: &PgPool) -> String {
        let mut out = String::with_capacity(4096);

        {
            let inner = self.lock();

            out.push_str(
                "# HELP neolist_http_requests_total Requests by method, route and status.\n\
                 # TYPE neolist_http_requests_total counter\n",
            );
            let mut rows: Vec<_> = inner.http.iter().collect();
            rows.sort_by(|a, b| a.0.cmp(b.0));
            for ((method, route, status), stats) in rows {
                let _ = writeln!(
                    out,
                    "neolist_http_requests_total{{method=\"{}\",route=\"{}\",status=\"{}\"}} {}",
                    escape(method),
                    escape(route),
                    status,
                    stats.requests
                );
            }

            out.push_str(
                "# HELP neolist_http_request_duration_seconds Time spent serving requests.\n\
                 # TYPE neolist_http_request_duration_seconds summary\n",
            );
            for ((method, route, status), stats) in inner.http.iter() {
                let labels = format!(
                    "method=\"{}\",route=\"{}\",status=\"{status}\"",
                    escape(method),
                    escape(route)
                );
                let _ = writeln!(
                    out,
                    "neolist_http_request_duration_seconds_sum{{{labels}}} {:.6}",
                    stats.duration.as_secs_f64()
                );
                let _ = writeln!(
                    out,
                    "neolist_http_request_duration_seconds_count{{{labels}}} {}",
                    stats.requests
                );
            }

            out.push_str(
                "# HELP neolist_sync_push_results_total Push operations by result status.\n\
                 # TYPE neolist_sync_push_results_total counter\n",
            );
            for (status, count) in &inner.push {
                let _ = writeln!(
                    out,
                    "neolist_sync_push_results_total{{status=\"{}\"}} {count}",
                    escape(status)
                );
            }

            out.push_str(
                "# HELP neolist_avatar_cache_total Profile picture cache lookups.\n\
                 # TYPE neolist_avatar_cache_total counter\n",
            );
            for (result, count) in &inner.avatar {
                let _ = writeln!(
                    out,
                    "neolist_avatar_cache_total{{result=\"{result}\"}} {count}"
                );
            }

            out.push_str(
                "# HELP neolist_rate_limited_total Requests rejected by the token bucket.\n\
                 # TYPE neolist_rate_limited_total counter\n",
            );
            let _ = writeln!(out, "neolist_rate_limited_total {}", inner.rate_limited);

            out.push_str(
                "# HELP neolist_compaction_runs_total Tombstone compaction runs.\n\
                 # TYPE neolist_compaction_runs_total counter\n",
            );
            let _ = writeln!(
                out,
                "neolist_compaction_runs_total {}",
                inner.compaction_runs
            );

            out.push_str(
                "# HELP neolist_tombstones_purged_total Rows removed by compaction.\n\
                 # TYPE neolist_tombstones_purged_total counter\n",
            );
            let _ = writeln!(
                out,
                "neolist_tombstones_purged_total {}",
                inner.tombstones_purged
            );
        }

        self.render_gauges(pool, &mut out).await;
        out
    }

    async fn render_gauges(&self, pool: &PgPool, out: &mut String) {
        let users: Option<(i64, i64)> = sqlx::query_as(
            "SELECT count(*) FILTER (WHERE status = 'active'), \
                    count(*) FILTER (WHERE status <> 'active') FROM users",
        )
        .fetch_optional(pool)
        .await
        .ok()
        .flatten();
        if let Some((active, disabled)) = users {
            out.push_str("# HELP neolist_users Accounts by status.\n# TYPE neolist_users gauge\n");
            let _ = writeln!(out, "neolist_users{{status=\"active\"}} {active}");
            let _ = writeln!(out, "neolist_users{{status=\"disabled\"}} {disabled}");
        }

        let workspaces: Vec<(String, i64)> = sqlx::query_as(
            "SELECT kind, count(*) FROM workspaces WHERE deleted_at IS NULL GROUP BY kind",
        )
        .fetch_all(pool)
        .await
        .unwrap_or_default();
        if !workspaces.is_empty() {
            out.push_str(
                "# HELP neolist_workspaces Live workspaces by kind.\n# TYPE neolist_workspaces gauge\n",
            );
            for (kind, count) in workspaces {
                let _ = writeln!(
                    out,
                    "neolist_workspaces{{kind=\"{}\"}} {count}",
                    escape(&kind)
                );
            }
        }

        let counts: Option<(i64, i64, i64, i64, i64, i64)> = sqlx::query_as(
            "SELECT count(*) FILTER (WHERE deleted_at IS NULL AND status = 'open'), \
                    count(*) FILTER (WHERE deleted_at IS NULL AND status = 'completed'), \
                    count(*) FILTER (WHERE deleted_at IS NULL AND completed_at > now() - interval '24 hours'), \
                    count(*) FILTER (WHERE deleted_at IS NULL AND completed_at > now() - interval '7 days'), \
                    count(*) FILTER (WHERE deleted_at IS NULL AND completed_at > now() - interval '30 days'), \
                    count(*) FILTER (WHERE deleted_at IS NOT NULL) \
               FROM tasks",
        )
        .fetch_optional(pool)
        .await
        .ok()
        .flatten();
        if let Some((open, completed, last_day, last_week, last_month, tombstones)) = counts {
            out.push_str(
                "# HELP neolist_tasks Tasks by state, plus recent completions.\n# TYPE neolist_tasks gauge\n",
            );
            let _ = writeln!(out, "neolist_tasks{{state=\"open\"}} {open}");
            let _ = writeln!(out, "neolist_tasks{{state=\"completed\"}} {completed}");
            let _ = writeln!(out, "neolist_tasks{{state=\"tombstone\"}} {tombstones}");
            out.push_str(
                "# HELP neolist_tasks_completed Tasks completed recently.\n# TYPE neolist_tasks_completed gauge\n",
            );
            let _ = writeln!(out, "neolist_tasks_completed{{window=\"24h\"}} {last_day}");
            let _ = writeln!(out, "neolist_tasks_completed{{window=\"7d\"}} {last_week}");
            let _ = writeln!(
                out,
                "neolist_tasks_completed{{window=\"30d\"}} {last_month}"
            );
        }

        let floor: Option<i64> =
            sqlx::query_scalar("SELECT compacted_server_seq FROM sync_compaction")
                .fetch_optional(pool)
                .await
                .ok()
                .flatten();
        let latest: Option<i64> = sqlx::query_scalar("SELECT last_value FROM sync_global_seq")
            .fetch_optional(pool)
            .await
            .ok()
            .flatten();
        if let (Some(floor), Some(latest)) = (floor, latest) {
            out.push_str(
                "# HELP neolist_sync_seq Sync sequence floor and latest value.\n\
                 # TYPE neolist_sync_seq gauge\n",
            );
            let _ = writeln!(out, "neolist_sync_seq{{kind=\"compacted\"}} {floor}");
            let _ = writeln!(out, "neolist_sync_seq{{kind=\"latest\"}} {latest}");
        }
    }
}

/// Records every request except the scrape itself.
pub async fn track(State(state): State<AppState>, request: Request, next: Next) -> Response {
    let path = request.uri().path().to_string();
    if path == "/metrics" {
        return next.run(request).await;
    }
    let method = request.method().as_str().to_string();
    let route = request
        .extensions()
        .get::<MatchedPath>()
        .map(|matched| matched.as_str().to_string())
        .unwrap_or_else(|| "unmatched".to_string());

    let started = std::time::Instant::now();
    let response = next.run(request).await;
    state.metrics.record_http(
        &method,
        &route,
        response.status().as_u16(),
        started.elapsed(),
    );
    response
}

/// `GET /metrics`. When a token is configured, scrape with a bearer token.
pub async fn serve(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Response, crate::error::ApiError> {
    let Some(expected) = state.config.metrics_token.as_deref() else {
        return Err(crate::error::ApiError::new(
            StatusCode::NOT_FOUND,
            "NOT_FOUND",
            "metrics are disabled",
        ));
    };
    let presented = headers
        .get(header::AUTHORIZATION)
        .and_then(|value| value.to_str().ok())
        .and_then(|value| value.strip_prefix("Bearer "))
        .unwrap_or_default();
    if !constant_time_eq(
        sha256_hex(expected).as_bytes(),
        sha256_hex(presented).as_bytes(),
    ) {
        return Err(crate::error::ApiError::new(
            StatusCode::UNAUTHORIZED,
            "INVALID_TOKEN",
            "metrics require a bearer token",
        ));
    }

    let body = state.metrics.render(&state.pool).await;
    Ok((
        [(
            header::CONTENT_TYPE,
            HeaderValue::from_static("text/plain; version=0.0.4; charset=utf-8"),
        )],
        body,
    )
        .into_response())
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (left, right) in a.iter().zip(b.iter()) {
        diff |= left ^ right;
    }
    diff == 0
}

fn escape(value: &str) -> String {
    value
        .replace('\\', "\\\\")
        .replace('"', "\\\"")
        .replace('\n', "\\n")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn renders_counters_in_prometheus_format() {
        let metrics = Metrics::default();
        metrics.record_push("applied");
        metrics.record_push("applied");
        metrics.record_avatar_cache(true);
        metrics.record_rate_limited();
        metrics.record_compaction(7);
        metrics.record_http("GET", "/v1/meta", 200, Duration::from_millis(2));

        // The gauges need a database; without one they are simply skipped.
        let pool = sqlx::postgres::PgPoolOptions::new()
            .max_connections(1)
            .acquire_timeout(Duration::from_millis(50))
            .connect_lazy("postgres://user:pass@127.0.0.1:1/neolist")
            .expect("lazy pool");
        let text = metrics.render(&pool).await;

        assert!(text.contains(
            "neolist_http_requests_total{method=\"GET\",route=\"/v1/meta\",status=\"200\"} 1"
        ));
        assert!(text.contains("neolist_sync_push_results_total{status=\"applied\"} 2"));
        assert!(text.contains("neolist_avatar_cache_total{result=\"hit\"} 1"));
        assert!(text.contains("neolist_rate_limited_total 1"));
        assert!(text.contains("neolist_tombstones_purged_total 7"));
        assert!(text.contains("neolist_http_request_duration_seconds_count"));
    }

    #[test]
    fn escapes_label_values() {
        assert_eq!(escape("a\"b\\c\nd"), "a\\\"b\\\\c\\nd");
    }
}
