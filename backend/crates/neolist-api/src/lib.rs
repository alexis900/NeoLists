pub mod avatars;
pub mod error;
pub mod extractors;
pub mod mail;
pub mod routes;
pub mod state;

use axum::{
    extract::State,
    http::StatusCode,
    routing::{delete, get, post},
    Json, Router,
};
use serde::Serialize;
use tower_http::{cors::CorsLayer, limit::RequestBodyLimitLayer, trace::TraceLayer};

use crate::state::AppState;

#[derive(Serialize)]
struct NeoIdMeta {
    enabled: bool,
    issuer: String,
    client_id: String,
    redirect_uri: String,
    scopes: String,
}

#[derive(Serialize)]
struct MetaResponse {
    service: &'static str,
    version: &'static str,
    auth_providers: Vec<&'static str>,
    max_sync_batch_size: usize,
    neoid: Option<NeoIdMeta>,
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
    let neoid = if state.config.auth_mode.neoid_enabled() {
        state.neoid.as_ref().map(|client| {
            auth_providers.push("oidc_neoid");
            let config = client.config();
            NeoIdMeta {
                enabled: true,
                issuer: config.issuer.clone(),
                client_id: config.client_id.clone(),
                redirect_uri: config.redirect_uri.clone(),
                scopes: config.scopes.clone(),
            }
        })
    } else {
        None
    };

    Json(MetaResponse {
        service: "neolist-server",
        version: env!("CARGO_PKG_VERSION"),
        auth_providers,
        max_sync_batch_size: state.config.max_sync_batch_size,
        neoid,
    })
}

pub fn build_router(state: AppState) -> Router {
    let v1 = Router::new()
        .route("/meta", get(meta))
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
            "/workspaces/{workspace_id}/transfer",
            post(routes::workspaces::transfer_ownership),
        )
        .route(
            "/invitations/accept",
            post(routes::workspaces::accept_workspace_invitation),
        )
        .route("/sync/push", post(routes::sync::push))
        .route("/sync/events", get(routes::sync::events))
        .route("/sync/pull", get(routes::sync::pull));

    Router::new()
        .route("/healthz", get(healthz))
        .route("/readyz", get(readyz))
        .nest("/v1", v1)
        .layer(RequestBodyLimitLayer::new(1024 * 1024))
        .layer(TraceLayer::new_for_http())
        .layer(CorsLayer::permissive())
        .with_state(state)
}
