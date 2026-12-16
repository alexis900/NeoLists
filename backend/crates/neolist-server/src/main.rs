#![forbid(unsafe_code)]

use std::{env, fs, net::SocketAddr, sync::Arc};

use neolist_api::{
    build_router,
    mail::MailGateway,
    state::{ApiConfig, AppState, AuthMode, RegistrationMode},
};
use neolist_auth::{
    neoid::{NeoIdClient, NeoIdConfig},
    JwtService, LocalPasswordProvider,
};
use serde::Deserialize;
use sqlx::postgres::PgPoolOptions;
use tracing_subscriber::{layer::SubscriberExt, util::SubscriberInitExt};

#[derive(Debug, Default, Deserialize)]
struct FileConfig {
    server: Option<ServerSection>,
    database: Option<DatabaseSection>,
    auth: Option<AuthSection>,
    neoid: Option<NeoIdSection>,
    mail: Option<MailSection>,
    admin: Option<AdminSection>,
}

#[derive(Debug, Default, Deserialize)]
struct ServerSection {
    bind_addr: Option<String>,
    max_sync_batch_size: Option<usize>,
    tombstone_retention_days: Option<i64>,
    compaction_interval_hours: Option<u64>,
    trusted_proxies: Option<String>,
}

#[derive(Debug, Default, Deserialize)]
struct DatabaseSection {
    url: Option<String>,
    max_connections: Option<u32>,
}

#[derive(Debug, Default, Deserialize)]
struct AuthSection {
    registration_mode: Option<String>,
    auth_mode: Option<String>,
    access_token_ttl_seconds: Option<i64>,
    refresh_token_ttl_days: Option<i64>,
    jwt_issuer: Option<String>,
}

#[derive(Debug, Default, Deserialize)]
struct NeoIdSection {
    issuer: Option<String>,
    client_id: Option<String>,
    redirect_uri: Option<String>,
    scopes: Option<String>,
    insecure_tls: Option<bool>,
}

#[derive(Debug, Default, Deserialize)]
struct AdminSection {
    token: Option<String>,
}

#[derive(Debug, Default, Deserialize)]
struct MailSection {
    gateway_url: Option<String>,
    gateway_token: Option<String>,
    insecure_tls: Option<bool>,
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

    let file_cfg: FileConfig = match env::var("NEOLIST_CONFIG") {
        Ok(path) if !path.trim().is_empty() => {
            let raw = fs::read_to_string(path.trim())
                .map_err(|error| format!("cannot read NEOLIST_CONFIG {}: {error}", path.trim()))?;
            toml::from_str(&raw)
                .map_err(|error| format!("invalid NEOLIST_CONFIG {}: {error}", path.trim()))?
        }
        _ => FileConfig::default(),
    };

    let bind_addr: SocketAddr = env::var("NEOLIST_BIND_ADDR")
        .ok()
        .or_else(|| file_cfg.server.as_ref().and_then(|s| s.bind_addr.clone()))
        .unwrap_or_else(|| "0.0.0.0:8080".to_string())
        .parse()?;

    let database_url = env::var("NEOLIST_DATABASE_URL")
        .ok()
        .or_else(|| file_cfg.database.as_ref().and_then(|d| d.url.clone()))
        .unwrap_or_else(|| {
            "postgres://neolist:neolist_dev_change_me@localhost:5432/neolist".into()
        });

    let max_connections = file_cfg
        .database
        .as_ref()
        .and_then(|d| d.max_connections)
        .unwrap_or(10);

    // Fail closed: every deployment that reaches the network must bring its own
    // secret, otherwise anyone could forge access tokens.
    let jwt_secret = match env::var("NEOLIST_JWT_SECRET") {
        Ok(value) if !value.trim().is_empty() && value.len() >= 32 => value,
        Ok(_) => {
            return Err("NEOLIST_JWT_SECRET must be at least 32 characters long".into());
        }
        Err(_) if env::var("NEOLIST_ALLOW_INSECURE_JWT_SECRET").as_deref() == Ok("1") => {
            tracing::warn!("using the development JWT secret; never expose this server");
            "dev-insecure-secret-change-in-production-32bytes".to_string()
        }
        Err(_) => {
            return Err(
                "NEOLIST_JWT_SECRET is not set; export a random 32+ character secret \
                 (NEOLIST_ALLOW_INSECURE_JWT_SECRET=1 only for throwaway local runs)"
                    .into(),
            );
        }
    };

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
    if !(60..=3600).contains(&access_ttl) {
        return Err("access_token_ttl_seconds must be between 60 and 3600".into());
    }

    let refresh_ttl = file_cfg
        .auth
        .as_ref()
        .and_then(|a| a.refresh_token_ttl_days)
        .unwrap_or(30);
    if !(1..=365).contains(&refresh_ttl) {
        return Err("refresh_token_ttl_days must be between 1 and 365".into());
    }

    let registration_mode = env::var("NEOLIST_REGISTRATION_MODE").ok().or_else(|| {
        file_cfg
            .auth
            .as_ref()
            .and_then(|a| a.registration_mode.clone())
    });
    let reg_mode = match registration_mode.as_deref().map(str::trim) {
        None | Some("") | Some("open") => RegistrationMode::Open,
        Some("invite_only") => RegistrationMode::InviteOnly,
        Some(other) => {
            return Err(format!(
                "invalid NEOLIST_REGISTRATION_MODE {other:?}; expected open or invite_only"
            )
            .into());
        }
    };

    let auth_mode = AuthMode::parse(
        env::var("NEOLIST_AUTH_MODE")
            .ok()
            .or_else(|| file_cfg.auth.as_ref().and_then(|a| a.auth_mode.clone()))
            .as_deref(),
    )
    .map_err(|error| format!("NEOLIST_AUTH_MODE is invalid: {error}"))?;

    let metrics_token = env::var("NEOLIST_METRICS_TOKEN")
        .ok()
        .map(|value| value.trim().to_string())
        .filter(|value| !value.is_empty());

    let max_sync_batch_size = file_cfg
        .server
        .as_ref()
        .and_then(|s| s.max_sync_batch_size)
        .unwrap_or(100);
    if !(1..=1000).contains(&max_sync_batch_size) {
        return Err("max_sync_batch_size must be between 1 and 1000".into());
    }

    let tombstone_retention_days = env::var("NEOLIST_TOMBSTONE_RETENTION_DAYS")
        .ok()
        .and_then(|value| value.trim().parse::<i64>().ok())
        .or_else(|| {
            file_cfg
                .server
                .as_ref()
                .and_then(|s| s.tombstone_retention_days)
        })
        .unwrap_or(90);

    if !(1..=3650).contains(&tombstone_retention_days) {
        return Err("NEOLIST_TOMBSTONE_RETENTION_DAYS must be between 1 and 3650".into());
    }

    let compaction_interval_hours = env::var("NEOLIST_COMPACTION_INTERVAL_HOURS")
        .ok()
        .and_then(|value| value.trim().parse::<u64>().ok())
        .or_else(|| {
            file_cfg
                .server
                .as_ref()
                .and_then(|s| s.compaction_interval_hours)
        })
        .unwrap_or(6);
    if !(1..=168).contains(&compaction_interval_hours) {
        return Err("compaction_interval_hours must be between 1 and 168".into());
    }

    let ca_cert_pem = match env::var("NEOLIST_CA_CERT_FILE") {
        Ok(path) if !path.trim().is_empty() => Some(fs::read(path.trim())?),
        _ => None,
    };

    let neoid = {
        let issuer = env::var("NEOLIST_NEODID_ISSUER")
            .ok()
            .or_else(|| file_cfg.neoid.as_ref().and_then(|n| n.issuer.clone()));
        let client_id = env::var("NEOLIST_NEODID_CLIENT_ID")
            .ok()
            .or_else(|| file_cfg.neoid.as_ref().and_then(|n| n.client_id.clone()));
        let redirect_uri = env::var("NEOLIST_NEODID_REDIRECT_URI")
            .ok()
            .or_else(|| file_cfg.neoid.as_ref().and_then(|n| n.redirect_uri.clone()));

        match (issuer, client_id, redirect_uri) {
            (Some(issuer), Some(client_id), Some(redirect_uri))
                if !issuer.trim().is_empty()
                    && !client_id.trim().is_empty()
                    && !redirect_uri.trim().is_empty() =>
            {
                let scopes = env::var("NEOLIST_NEODID_SCOPES")
                    .ok()
                    .or_else(|| file_cfg.neoid.as_ref().and_then(|n| n.scopes.clone()))
                    .unwrap_or_else(|| "openid profile email".to_string());
                let insecure_tls = env::var("NEOLIST_NEODID_INSECURE_TLS")
                    .ok()
                    .map(|value| matches!(value.as_str(), "1" | "true" | "TRUE"))
                    .or_else(|| file_cfg.neoid.as_ref().and_then(|n| n.insecure_tls))
                    .unwrap_or(false);

                Some(Arc::new(NeoIdClient::new(NeoIdConfig {
                    issuer,
                    client_id,
                    redirect_uri,
                    scopes,
                    insecure_tls,
                    ca_cert_pem: ca_cert_pem.clone(),
                })?))
            }
            _ => None,
        }
    };

    if auth_mode.local_password_enabled() {
        tracing::warn!(
            "local password sign-in is enabled; it has no second factor, so keep it for \
             break-glass use and prefer NEOLIST_AUTH_MODE=neoid"
        );
    }

    if auth_mode == AuthMode::NeoId && neoid.is_none() {
        return Err(
            "NEOLIST_AUTH_MODE=neoid needs NEOLIST_NEODID_ISSUER and NEOLIST_NEODID_CLIENT_ID; \
             otherwise nobody could sign in"
                .into(),
        );
    }

    let mail_gateway = {
        let url = env::var("NEOLIST_MAIL_GATEWAY_URL")
            .ok()
            .or_else(|| file_cfg.mail.as_ref().and_then(|m| m.gateway_url.clone()));
        let token = secret_from_env("NEOLIST_MAIL_GATEWAY_TOKEN")
            .or_else(|| file_cfg.mail.as_ref().and_then(|m| m.gateway_token.clone()));
        let insecure_tls = env::var("NEOLIST_MAIL_GATEWAY_INSECURE_TLS")
            .ok()
            .map(|value| matches!(value.as_str(), "1" | "true" | "TRUE"))
            .or_else(|| file_cfg.mail.as_ref().and_then(|m| m.insecure_tls))
            .unwrap_or(false);
        match (url, token) {
            (Some(url), Some(token)) if !url.trim().is_empty() && !token.trim().is_empty() => {
                Some(Arc::new(MailGateway::new(
                    url.trim(),
                    token.trim(),
                    insecure_tls,
                    ca_cert_pem.clone(),
                )?))
            }
            _ => None,
        }
    };

    let admin_token = env::var("NEOLIST_ADMIN_TOKEN")
        .ok()
        .map(|value| value.trim().to_string())
        .filter(|value| !value.is_empty())
        .or_else(|| {
            file_cfg
                .admin
                .as_ref()
                .and_then(|a| a.token.clone())
                .map(|value| value.trim().to_string())
                .filter(|value| !value.is_empty())
        })
        .or_else(|| {
            env::var("NEOLIST_ADMIN_TOKEN_FILE")
                .ok()
                .and_then(|path| fs::read_to_string(path.trim()).ok())
                .map(|value| value.trim().to_string())
                .filter(|value| !value.is_empty())
        });

    if let Some(token) = admin_token.as_deref() {
        if token.len() < 32 {
            return Err("NEOLIST_ADMIN_TOKEN must be at least 32 characters long".into());
        }
    }
    let help_dir = env::var("NEOLIST_HELP_DIR")
        .ok()
        .map(|value| value.trim().to_string())
        .filter(|value| !value.is_empty())
        .map(std::path::PathBuf::from);

    let trusted_proxies = neolist_api::state::TrustedProxies::parse(
        &env::var("NEOLIST_TRUSTED_PROXIES")
            .ok()
            .or_else(|| {
                file_cfg
                    .server
                    .as_ref()
                    .and_then(|s| s.trusted_proxies.clone())
            })
            .unwrap_or_default(),
    )
    .map_err(|error| format!("NEOLIST_TRUSTED_PROXIES is invalid: {error}"))?;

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
            auth_mode,
            refresh_token_ttl_days: refresh_ttl,
            max_sync_batch_size,
            metrics_token,
            admin_token,
            help_dir,
            trusted_proxies,
        },
        neoid,
        mail_gateway,
        avatars: neolist_api::avatars::AvatarCache::default(),
        rate_limiter: neolist_api::rate_limit::RateLimiter::default(),
        metrics: neolist_api::metrics::Metrics::default(),
        sync_events: tokio::sync::broadcast::channel(256).0,
        admin_sessions: neolist_api::state::AdminSessions::default(),
    };

    let compaction_pool = state.pool.clone();
    let compaction_metrics = state.metrics.clone();
    let app = build_router(state);

    tracing::info!(
        retention_days = tombstone_retention_days,
        interval_hours = compaction_interval_hours,
        "tombstone compaction scheduled"
    );
    tokio::spawn(async move {
        let period = std::time::Duration::from_secs(compaction_interval_hours.saturating_mul(3600));
        loop {
            match neolist_sync::compact_tombstones(&compaction_pool, tombstone_retention_days).await
            {
                Ok(report) => {
                    let purged = report.tasks
                        + report.lists
                        + report.list_items
                        + report.labels
                        + report.memberships
                        + report.workspaces
                        + report.ledger_operations;
                    compaction_metrics.record_compaction(purged);
                    if report.removed_anything() {
                        tracing::info!(?report, "purged sync tombstones");
                    }
                }
                Err(error) => tracing::warn!(%error, "tombstone compaction failed"),
            }
            tokio::time::sleep(period).await;
        }
    });

    tracing::info!("NeoList server listening on http://{bind_addr}");
    let listener = tokio::net::TcpListener::bind(bind_addr).await?;
    axum::serve(
        listener,
        app.into_make_service_with_connect_info::<SocketAddr>(),
    )
    .await?;
    Ok(())
}

/// Reads a secret from the environment, falling back to `<NAME>_FILE`.
fn secret_from_env(name: &str) -> Option<String> {
    if let Ok(value) = env::var(name) {
        let value = value.trim();
        if !value.is_empty() {
            return Some(value.to_owned());
        }
    }
    let path = env::var(format!("{name}_FILE")).ok()?;
    let value = fs::read_to_string(path).ok()?;
    let value = value.trim();
    (!value.is_empty()).then(|| value.to_owned())
}
