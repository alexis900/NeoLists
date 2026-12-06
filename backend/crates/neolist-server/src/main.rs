use std::{env, fs, net::SocketAddr};

use neolist_api::{
    build_router,
    state::{ApiConfig, AppState, RegistrationMode},
};
use neolist_auth::{JwtService, LocalPasswordProvider};
use serde::Deserialize;
use sqlx::postgres::PgPoolOptions;
use tracing_subscriber::{layer::SubscriberExt, util::SubscriberInitExt};

#[derive(Debug, Default, Deserialize)]
struct FileConfig {
    server: Option<ServerSection>,
    database: Option<DatabaseSection>,
    auth: Option<AuthSection>,
}

#[derive(Debug, Default, Deserialize)]
struct ServerSection {
    bind_addr: Option<String>,
    max_sync_batch_size: Option<usize>,
}

#[derive(Debug, Default, Deserialize)]
struct DatabaseSection {
    url: Option<String>,
    max_connections: Option<u32>,
}

#[derive(Debug, Default, Deserialize)]
struct AuthSection {
    registration_mode: Option<String>,
    access_token_ttl_seconds: Option<i64>,
    refresh_token_ttl_days: Option<i64>,
    jwt_issuer: Option<String>,
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    tracing_subscriber::registry()
        .with(
            tracing_subscriber::EnvFilter::try_from_default_env()
                .unwrap_or_else(|_| "neolist_server=info,neolist_api=info,tower_http=info".into()),
        )
        .with(tracing_subscriber::fmt::layer())
        .init();

    let file_cfg: FileConfig = env::var("NEOLIST_CONFIG")
        .ok()
        .and_then(|path| fs::read_to_string(path).ok())
        .and_then(|raw| toml::from_str(&raw).ok())
        .unwrap_or_default();

    let bind_addr: SocketAddr = env::var("NEOLIST_BIND_ADDR")
        .ok()
        .or_else(|| file_cfg.server.as_ref().and_then(|s| s.bind_addr.clone()))
        .unwrap_or_else(|| "0.0.0.0:8080".to_string())
        .parse()?;

    let database_url = env::var("NEOLIST_DATABASE_URL")
        .ok()
        .or_else(|| file_cfg.database.as_ref().and_then(|d| d.url.clone()))
        .unwrap_or_else(|| "postgres://neolist:neolist_dev_change_me@localhost:5432/neolist".into());

    let max_connections = file_cfg
        .database
        .as_ref()
        .and_then(|d| d.max_connections)
        .unwrap_or(10);

    let jwt_secret = env::var("NEOLIST_JWT_SECRET")
        .unwrap_or_else(|_| "dev-insecure-secret-change-in-production-32bytes".to_string());

    let jwt_issuer = file_cfg
        .auth
        .as_ref()
        .and_then(|a| a.jwt_issuer.clone())
        .unwrap_or_else(|| "neolist".to_string());

    let access_ttl = file_cfg
        .auth
        .as_ref()
        .and_then(|a| a.access_token_ttl_seconds)
        .unwrap_or(900);

    let refresh_ttl = file_cfg
        .auth
        .as_ref()
        .and_then(|a| a.refresh_token_ttl_days)
        .unwrap_or(30);

    let reg_mode = match env::var("NEOLIST_REGISTRATION_MODE")
        .ok()
        .or_else(|| {
            file_cfg
                .auth
                .as_ref()
                .and_then(|a| a.registration_mode.clone())
        })
        .as_deref()
    {
        Some("invite_only") => RegistrationMode::InviteOnly,
        _ => RegistrationMode::Open,
    };

    let max_sync_batch_size = file_cfg
        .server
        .as_ref()
        .and_then(|s| s.max_sync_batch_size)
        .unwrap_or(100);

    let pool = PgPoolOptions::new()
        .max_connections(max_connections)
        .connect(&database_url)
        .await?;

    sqlx::migrate!("../../migrations").run(&pool).await?;

    let state = AppState {
        pool,
        jwt: JwtService::new(&jwt_secret, jwt_issuer, access_ttl),
        password_provider: LocalPasswordProvider,
        config: ApiConfig {
            registration_mode: reg_mode,
            refresh_token_ttl_days: refresh_ttl,
            max_sync_batch_size,
        },
    };

    let app = build_router(state);
    tracing::info!("NeoList server listening on http://{bind_addr}");
    let listener = tokio::net::TcpListener::bind(bind_addr).await?;
    axum::serve(listener, app).await?;
    Ok(())
}
