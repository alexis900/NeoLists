#![forbid(unsafe_code)]

pub mod audit;
pub mod avatars;
pub mod error;
pub mod extractors;
pub mod mail;
pub mod metrics;
pub mod rate_limit;
pub mod routes;
pub mod state;

use axum::{
    extract::{Request, State},
    http::{header, HeaderValue, StatusCode},
    middleware::Next,
    response::Response,
    routing::{delete, get, post},
    Json, Router,
};
use serde::Serialize;
use tower_http::{limit::RequestBodyLimitLayer, trace::TraceLayer};

use crate::state::AppState;

#[derive(Serialize)]
struct MetaResponse {
    service: &'static str,
    version: &'static str,
    auth_providers: Vec<&'static str>,
    max_sync_batch_size: usize,
}

async fn healthz() -> StatusCode {
    StatusCode::OK
}

async fn readyz(State(state): State<AppState>) -> StatusCode {
    match sqlx::query_scalar::<_, i32>("SELECT 1")
        .fetch_one(&state.pool)
        .await
    {
        Ok(_) => StatusCode::OK,
        Err(_) => StatusCode::SERVICE_UNAVAILABLE,
    }
}

async fn meta(State(state): State<AppState>) -> Json<MetaResponse> {
    let mut auth_providers = Vec::new();
    if state.config.auth_mode.local_password_enabled() {
        auth_providers.push("local_password");
    }
    // The OIDC client settings stay in /v1/auth/neoid/config, which the app
    // needs before it signs in; the public meta only lists the providers.
    if state.config.auth_mode.neoid_enabled() && state.neoid.is_some() {
        auth_providers.push("oidc_neoid");
    }

    Json(MetaResponse {
        service: "neolist-server",
        version: env!("CARGO_PKG_VERSION"),
        auth_providers,
        max_sync_batch_size: state.config.max_sync_batch_size,
    })
}

/// Adds the baseline browser hardening headers to every response without
/// clobbering handlers that set their own cache policy (avatars, assets).
async fn security_headers(request: Request, next: Next) -> Response {
    let mut response = next.run(request).await;
    let headers = response.headers_mut();
    headers
        .entry("x-content-type-options")
        .or_insert(HeaderValue::from_static("nosniff"));
    headers
        .entry(header::REFERRER_POLICY)
        .or_insert(HeaderValue::from_static("no-referrer"));
    headers
        .entry("x-frame-options")
        .or_insert(HeaderValue::from_static("DENY"));
    headers
        .entry("permissions-policy")
        .or_insert(HeaderValue::from_static(
            "camera=(), microphone=(), geolocation=()",
        ));
    headers
        .entry("cross-origin-opener-policy")
        .or_insert(HeaderValue::from_static("same-origin"));
    headers
        .entry("cross-origin-resource-policy")
        .or_insert(HeaderValue::from_static("same-origin"));
    headers
        .entry(header::STRICT_TRANSPORT_SECURITY)
        .or_insert(HeaderValue::from_static(
            "max-age=31536000; includeSubDomains",
        ));
    if !headers.contains_key(header::CACHE_CONTROL) {
        headers.insert(header::CACHE_CONTROL, HeaderValue::from_static("no-store"));
    }
    response
}

pub fn build_router(state: AppState) -> Router {
    let v1 = Router::new()
        .route("/meta", get(meta))
        .route("/help", get(routes::help::get_help))
        .route("/auth/register", post(routes::auth::register))
        .route("/auth/login", post(routes::auth::login))
        .route("/auth/refresh", post(routes::auth::refresh))
        .route("/auth/logout", post(routes::auth::logout))
        .route("/auth/me", get(routes::auth::auth_methods))
        .route("/auth/avatar", get(routes::auth::avatar_image))
        .route(
            "/preferences",
            get(routes::preferences::get_preferences).put(routes::preferences::update_preferences),
        )
        .route("/auth/neoid/config", get(routes::auth::neoid_config))
        .route("/auth/neoid/exchange", post(routes::auth::neoid_exchange))
        .route("/devices", get(routes::auth::list_devices))
        .route("/devices/{device_id}", delete(routes::auth::delete_device))
        .route(
            "/workspaces",
            get(routes::workspaces::list_workspaces).post(routes::workspaces::create_workspace),
        )
        .route(
            "/workspaces/{workspace_id}",
            delete(routes::workspaces::delete_workspace)
                .patch(routes::workspaces::update_workspace_details),
        )
        .route(
            "/workspaces/{workspace_id}/members",
            get(routes::workspaces::list_members),
        )
        .route(
            "/workspaces/{workspace_id}/members/{user_id}",
            delete(routes::workspaces::delete_member),
        )
        .route(
            "/workspaces/{workspace_id}/members/{user_id}/avatar",
            get(routes::workspaces::member_avatar),
        )
        .route(
            "/workspaces/{workspace_id}/invitations",
            get(routes::workspaces::list_invitations)
                .post(routes::workspaces::create_workspace_invitation),
        )
        .route(
            "/workspaces/{workspace_id}/invitations/{invitation_id}",
            delete(routes::workspaces::revoke_workspace_invitation),
        )
        .route(
            "/workspaces/{workspace_id}/purge",
            post(routes::workspaces::purge_workspace),
        )
        .route(
            "/workspaces/{workspace_id}/transfer",
            post(routes::workspaces::transfer_ownership),
        )
        .route(
            "/invitations/accept",
            post(routes::workspaces::accept_workspace_invitation),
        )
        .route("/habits/progress", get(routes::habits::get_habits_progress))
        .route("/sync/push", post(routes::sync::push))
        .route("/sync/events", get(routes::sync::events))
        .route("/sync/pull", get(routes::sync::pull));

    let admin = Router::new()
        .route("/admin", get(routes::admin::page_redirect))
        .route("/admin/", get(routes::admin::page))
        .route("/admin/app.js", get(routes::admin::script))
        .route("/admin/style.css", get(routes::admin::style))
        .route("/admin/api/login", post(routes::admin::login))
        .route("/admin/api/logout", post(routes::admin::logout))
        .route("/admin/api/stats", get(routes::admin::stats))
        .route("/admin/api/users", get(routes::admin::users))
        .route(
            "/admin/api/users/{user_id}/status",
            post(routes::admin::set_user_status),
        )
        .route("/admin/api/workspaces", get(routes::admin::workspaces))
        .route("/admin/api/invitations", get(routes::admin::invitations))
        .route(
            "/admin/api/invitations/{invitation_id}/revoke",
            post(routes::admin::revoke_invitation),
        )
        .route("/admin/api/audit", get(routes::admin::audit))
        .route("/admin/api/purge", post(routes::admin::purge))
        .layer(axum::middleware::from_fn(routes::admin::guard_request));

    Router::new()
        .route("/healthz", get(healthz))
        .route("/readyz", get(readyz))
        .route("/metrics", get(metrics::serve))
        .merge(admin)
        .nest("/v1", v1)
        .layer(RequestBodyLimitLayer::new(1024 * 1024))
        .layer(axum::middleware::from_fn_with_state(
            state.clone(),
            rate_limit::guard,
        ))
        .layer(TraceLayer::new_for_http())
        .layer(axum::middleware::from_fn(security_headers))
        .layer(axum::middleware::from_fn_with_state(
            state.clone(),
            metrics::track,
        ))
        .with_state(state)
}

#[cfg(test)]
mod tests {
    use std::sync::Arc;

    use neolist_auth::neoid::{NeoIdClient, NeoIdConfig};
    use neolist_auth::{JwtService, LocalPasswordProvider};
    use sqlx::postgres::PgPoolOptions;

    use super::*;
    use crate::state::{ApiConfig, AuthMode, RegistrationMode};

    fn state(neoid: Option<NeoIdClient>) -> AppState {
        AppState {
            pool: PgPoolOptions::new()
                .connect_lazy("postgres://neolist:secret@localhost/neolist")
                .expect("lazy pool"),
            jwt: JwtService::new("test-secret-with-enough-bytes!!", "neolist".into(), 900),
            password_provider: LocalPasswordProvider,
            config: ApiConfig {
                registration_mode: RegistrationMode::Open,
                auth_mode: AuthMode::Both,
                refresh_token_ttl_days: 30,
                max_sync_batch_size: 100,
                metrics_token: None,
                admin_token: None,
                help_dir: None,
                trusted_proxies: crate::state::TrustedProxies::default(),
            },
            neoid: neoid.map(Arc::new),
            mail_gateway: None,
            avatars: crate::avatars::AvatarCache::default(),
            rate_limiter: crate::rate_limit::RateLimiter::default(),
            metrics: crate::metrics::Metrics::default(),
            sync_events: tokio::sync::broadcast::channel(4).0,
            admin_sessions: crate::state::AdminSessions::default(),
        }
    }

    fn neoid_client() -> NeoIdClient {
        NeoIdClient::new(NeoIdConfig {
            issuer: "https://id.example".into(),
            client_id: "neolist".into(),
            redirect_uri: "http://127.0.0.1:53682/callback".into(),
            scopes: "openid profile email".into(),
            insecure_tls: false,
            ca_cert_pem: None,
        })
        .expect("neoid client")
    }

    #[tokio::test]
    async fn meta_lists_the_providers_without_the_issuer() {
        let body = meta(State(state(Some(neoid_client())))).await.0;
        let json = serde_json::to_value(body).expect("serialize meta");

        assert_eq!(
            json["auth_providers"],
            serde_json::json!(["local_password", "oidc_neoid"])
        );
        assert!(
            json.get("neoid").is_none(),
            "meta still has the NeoID block: {json}"
        );
        assert!(
            !json.to_string().contains("id.example"),
            "meta leaks the issuer: {json}"
        );
    }

    #[tokio::test]
    async fn help_serves_markdown_in_both_languages() {
        let response = routes::help::get_help(
            State(state(None)),
            axum::http::HeaderMap::new(),
            axum::extract::Query(routes::help::HelpQuery {
                lang: Some("es".into()),
            }),
        )
        .await;
        assert_eq!(response.status(), StatusCode::OK);
        assert_eq!(
            response.headers().get(header::CONTENT_TYPE).unwrap(),
            "text/markdown; charset=utf-8"
        );
        assert_eq!(
            response.headers().get(header::CONTENT_LANGUAGE).unwrap(),
            "es"
        );
        let body = axum::body::to_bytes(response.into_body(), usize::MAX)
            .await
            .expect("help body");
        let text = String::from_utf8(body.to_vec()).expect("utf8 help");
        assert!(text.contains("# Ayuda de NeoList"));

        let english = routes::help::get_help(
            State(state(None)),
            axum::http::HeaderMap::new(),
            axum::extract::Query(routes::help::HelpQuery {
                lang: Some("en".into()),
            }),
        )
        .await;
        assert_eq!(
            english.headers().get(header::CONTENT_LANGUAGE).unwrap(),
            "en"
        );
        let body = axum::body::to_bytes(english.into_body(), usize::MAX)
            .await
            .expect("english help body");
        let text = String::from_utf8(body.to_vec()).expect("utf8 help");
        assert!(text.contains("# NeoList help"));
    }
}
