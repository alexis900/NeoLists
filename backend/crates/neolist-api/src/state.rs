use std::sync::Arc;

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

#[derive(Debug, Clone)]
pub struct ApiConfig {
    pub registration_mode: RegistrationMode,
    pub refresh_token_ttl_days: i64,
    pub max_sync_batch_size: usize,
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
    /// Notifies connected clients that a workspace changed.
    pub sync_events: tokio::sync::broadcast::Sender<SyncEvent>,
}

#[derive(Debug, Clone)]
pub struct SyncEvent {
    pub workspace_id: Uuid,
}
