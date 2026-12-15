use neolist_domain::{UserProfile, WorkspaceKind, WorkspaceRole};
use serde::{Deserialize, Serialize};
use sqlx::{PgPool, Postgres, Transaction};
use time::{Duration, OffsetDateTime};
use uuid::Uuid;

use crate::PersistenceError;

#[derive(Debug, Clone)]
pub struct NewDeviceInput {
    pub id: Uuid,
    pub name: String,
    pub platform: String,
    pub app_version: String,
}

#[derive(Debug, Clone)]
pub struct RegisteredSession {
    pub user: UserProfile,
    pub device_id: Uuid,
}

#[derive(Debug, Clone)]
pub struct LocalLoginRecord {
    pub user: UserProfile,
    pub password_hash: String,
}

#[derive(Debug, Clone)]
pub struct RotationOutcome {
    pub user_id: Uuid,
    pub device_id: Uuid,
}

#[derive(Debug, Clone, Serialize, Deserialize, sqlx::FromRow)]
pub struct DeviceInfo {
    pub id: Uuid,
    pub name: String,
    pub platform: String,
    pub app_version: String,
    #[serde(with = "time::serde::rfc3339")]
    pub last_seen_at: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub revoked_at: Option<OffsetDateTime>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
}

pub async fn register_local_user(
    pool: &PgPool,
    email: &str,
    display_name: &str,
    password_hash: &str,
    device: &NewDeviceInput,
    refresh_token_hash: &str,
    refresh_ttl_days: i64,
) -> Result<RegisteredSession, PersistenceError> {
    let mut tx = pool.begin().await?;

    let user_id = Uuid::now_v7();
    let identity_id = Uuid::now_v7();
    let workspace_id = Uuid::now_v7();
    let member_id = Uuid::now_v7();
    let session_id = Uuid::now_v7();
    let family_id = Uuid::now_v7();
    let expires_at = OffsetDateTime::now_utc() + Duration::days(refresh_ttl_days);

    let insert_user = sqlx::query(
        r#"
        INSERT INTO users (id, email, display_name, avatar_color, status)
        VALUES ($1, $2, $3, 'emerald', 'active')
        "#,
    )
    .bind(user_id)
    .bind(email)
    .bind(display_name)
    .execute(&mut *tx)
    .await;

    if let Err(err) = insert_user {
        if is_unique_violation(&err) {
            return Err(PersistenceError::EmailAlreadyExists);
        }
        return Err(err.into());
    }

    sqlx::query(
        r#"
        INSERT INTO auth_identities (id, user_id, provider, provider_subject, password_hash)
        VALUES ($1, $2, 'local_password', $3, $4)
        "#,
    )
    .bind(identity_id)
    .bind(user_id)
    .bind(email)
    .bind(password_hash)
    .execute(&mut *tx)
    .await?;

    sqlx::query(
        r#"
        INSERT INTO workspaces (id, kind, name, icon_key, owner_user_id)
        VALUES ($1, $2, 'Personal', 'person', $3)
        "#,
    )
    .bind(workspace_id)
    .bind(WorkspaceKind::Personal.as_str())
    .bind(user_id)
    .execute(&mut *tx)
    .await?;

    sqlx::query(
        r#"
        INSERT INTO workspace_members (id, workspace_id, user_id, role, status)
        VALUES ($1, $2, $3, $4, 'active')
        "#,
    )
    .bind(member_id)
    .bind(workspace_id)
    .bind(user_id)
    .bind(WorkspaceRole::Owner.as_str())
    .execute(&mut *tx)
    .await?;

    upsert_device(&mut tx, user_id, device).await?;

    sqlx::query(
        r#"
        INSERT INTO refresh_sessions (id, user_id, device_id, family_id, token_hash, expires_at)
        VALUES ($1, $2, $3, $4, $5, $6)
        "#,
    )
    .bind(session_id)
    .bind(user_id)
    .bind(device.id)
    .bind(family_id)
    .bind(refresh_token_hash)
    .bind(expires_at)
    .execute(&mut *tx)
    .await?;

    tx.commit().await?;

    Ok(RegisteredSession {
        user: UserProfile {
            id: user_id,
            email: Some(email.to_string()),
            display_name: display_name.to_string(),
            avatar_color: "emerald".to_string(),
            avatar_url: None,
        },
        device_id: device.id,
    })
}

/// Logs in (or provisions) a user authenticated by an external OIDC provider.
///
/// The identity is keyed by `(provider, provider_subject)`. When it is new and the
/// provider supplied a verified email, an existing local account with that email is
/// linked instead of creating a duplicate user.
#[allow(clippy::too_many_arguments)]
pub async fn login_oidc_user(
    pool: &PgPool,
    provider: &str,
    provider_subject: &str,
    email: Option<&str>,
    email_verified: bool,
    display_name: Option<&str>,
    avatar_url: Option<&str>,
    device: &NewDeviceInput,
    refresh_token_hash: &str,
    refresh_ttl_days: i64,
) -> Result<RegisteredSession, PersistenceError> {
    let mut tx = pool.begin().await?;

    let existing = sqlx::query_as::<_, (Uuid, Option<String>, String, String, String)>(
        r#"
        SELECT u.id, u.email, u.display_name, u.avatar_color, u.status
        FROM auth_identities ai
        JOIN users u ON u.id = ai.user_id
        WHERE ai.provider = $1 AND ai.provider_subject = $2
        "#,
    )
    .bind(provider)
    .bind(provider_subject)
    .fetch_optional(&mut *tx)
    .await?;

    let (user_id, user_email, user_name, avatar_color) = match existing {
        Some((id, email, name, color, status)) => {
            if status != "active" {
                return Err(PersistenceError::InvalidCredentials);
            }
            (id, email, name, color)
        }
        None => {
            let verified_email = if email_verified {
                email.map(str::to_string)
            } else {
                None
            };

            let linked = if let Some(address) = verified_email.as_deref() {
                sqlx::query_as::<_, (Uuid, Option<String>, String, String)>(
                    r#"
                    SELECT id, email, display_name, avatar_color
                    FROM users
                    WHERE lower(email) = lower($1) AND status = 'active'
                    "#,
                )
                .bind(address)
                .fetch_optional(&mut *tx)
                .await?
            } else {
                None
            };

            if let Some((id, email, name, color)) = linked {
                insert_identity(&mut tx, id, provider, provider_subject).await?;
                (id, email, name, color)
            } else {
                let id = Uuid::now_v7();
                let name = display_name
                    .map(str::trim)
                    .filter(|value| !value.is_empty())
                    .map(|value| value.chars().take(80).collect::<String>())
                    .unwrap_or_else(|| "NeoID user".to_string());

                let inserted = sqlx::query(
                    r#"
                    INSERT INTO users (id, email, display_name, avatar_color, status)
                    VALUES ($1, $2, $3, 'emerald', 'active')
                    ON CONFLICT (email) DO NOTHING
                    "#,
                )
                .bind(id)
                .bind(verified_email.as_deref())
                .bind(&name)
                .execute(&mut *tx)
                .await?;

                let (id, email, name, color, created) = if inserted.rows_affected() == 1 {
                    (id, verified_email, name, "emerald".to_string(), true)
                } else {
                    let (id, email, name, color) =
                        sqlx::query_as::<_, (Uuid, Option<String>, String, String)>(
                            r#"
                            SELECT id, email, display_name, avatar_color
                            FROM users
                            WHERE lower(email) = lower($1)
                            "#,
                        )
                        .bind(verified_email.as_deref().unwrap_or_default())
                        .fetch_one(&mut *tx)
                        .await?;
                    (id, email, name, color, false)
                };

                insert_identity(&mut tx, id, provider, provider_subject).await?;
                if created {
                    insert_personal_workspace(&mut tx, id).await?;
                }
                (id, email, name, color)
            }
        }
    };

    let avatar_url = match avatar_url {
        Some(url) => {
            sqlx::query("UPDATE users SET avatar_url = $2, updated_at = now() WHERE id = $1")
                .bind(user_id)
                .bind(url)
                .execute(&mut *tx)
                .await?;
            Some(url.to_string())
        }
        None => {
            sqlx::query_scalar::<_, Option<String>>("SELECT avatar_url FROM users WHERE id = $1")
                .bind(user_id)
                .fetch_one(&mut *tx)
                .await?
        }
    };

    upsert_device(&mut tx, user_id, device).await?;

    let session_id = Uuid::now_v7();
    let family_id = Uuid::now_v7();
    let expires_at = OffsetDateTime::now_utc() + Duration::days(refresh_ttl_days);
    sqlx::query(
        r#"
        INSERT INTO refresh_sessions (id, user_id, device_id, family_id, token_hash, expires_at)
        VALUES ($1, $2, $3, $4, $5, $6)
        "#,
    )
    .bind(session_id)
    .bind(user_id)
    .bind(device.id)
    .bind(family_id)
    .bind(refresh_token_hash)
    .bind(expires_at)
    .execute(&mut *tx)
    .await?;

    tx.commit().await?;

    Ok(RegisteredSession {
        user: UserProfile {
            id: user_id,
            email: user_email,
            display_name: user_name,
            avatar_color,
            avatar_url,
        },
        device_id: device.id,
    })
}

pub async fn find_local_login_by_email(
    pool: &PgPool,
    email: &str,
) -> Result<Option<LocalLoginRecord>, PersistenceError> {
    let row = sqlx::query_as::<
        _,
        (
            Uuid,
            Option<String>,
            String,
            String,
            String,
            String,
            Option<String>,
        ),
    >(
        r#"
        SELECT u.id, u.email, u.display_name, u.avatar_color, u.status, ai.password_hash,
               u.avatar_url
        FROM auth_identities ai
        JOIN users u ON u.id = ai.user_id
        WHERE ai.provider = 'local_password' AND ai.provider_subject = $1
        "#,
    )
    .bind(email)
    .fetch_optional(pool)
    .await?;

    Ok(row.and_then(
        |(id, email, display_name, avatar_color, status, password_hash, avatar_url)| {
            if status != "active" {
                return None;
            }
            Some(LocalLoginRecord {
                user: UserProfile {
                    id,
                    email,
                    display_name,
                    avatar_color,
                    avatar_url,
                },
                password_hash,
            })
        },
    ))
}

pub async fn create_login_session(
    pool: &PgPool,
    user_id: Uuid,
    device: &NewDeviceInput,
    refresh_token_hash: &str,
    refresh_ttl_days: i64,
) -> Result<(), PersistenceError> {
    let mut tx = pool.begin().await?;
    upsert_device(&mut tx, user_id, device).await?;

    let session_id = Uuid::now_v7();
    let family_id = Uuid::now_v7();
    let expires_at = OffsetDateTime::now_utc() + Duration::days(refresh_ttl_days);

    sqlx::query(
        r#"
        INSERT INTO refresh_sessions (id, user_id, device_id, family_id, token_hash, expires_at)
        VALUES ($1, $2, $3, $4, $5, $6)
        "#,
    )
    .bind(session_id)
    .bind(user_id)
    .bind(device.id)
    .bind(family_id)
    .bind(refresh_token_hash)
    .bind(expires_at)
    .execute(&mut *tx)
    .await?;

    tx.commit().await?;
    Ok(())
}

pub async fn rotate_refresh_session(
    pool: &PgPool,
    presented_token_hash: &str,
    device_id: Uuid,
    new_token_hash: &str,
    refresh_ttl_days: i64,
) -> Result<RotationOutcome, PersistenceError> {
    let mut tx = pool.begin().await?;

    let row = sqlx::query_as::<
        _,
        (
            Uuid,
            Uuid,
            Uuid,
            Uuid,
            OffsetDateTime,
            Option<OffsetDateTime>,
            Option<OffsetDateTime>,
            Option<OffsetDateTime>,
        ),
    >(
        r#"
        SELECT rs.id, rs.user_id, rs.device_id, rs.family_id, rs.expires_at,
               rs.rotated_at, rs.revoked_at, d.revoked_at
        FROM refresh_sessions rs
        JOIN devices d ON d.id = rs.device_id
        WHERE rs.token_hash = $1
        FOR UPDATE OF rs
        "#,
    )
    .bind(presented_token_hash)
    .fetch_optional(&mut *tx)
    .await?;

    let Some((
        session_id,
        user_id,
        stored_device_id,
        family_id,
        expires_at,
        rotated_at,
        revoked_at,
        device_revoked_at,
    )) = row
    else {
        return Err(PersistenceError::InvalidRefreshToken);
    };

    if stored_device_id != device_id || device_revoked_at.is_some() {
        return Err(PersistenceError::InvalidRefreshToken);
    }

    // Reuse detection: if already rotated or revoked, revoke whole family immediately.
    if rotated_at.is_some() || revoked_at.is_some() {
        sqlx::query(
            r#"
            UPDATE refresh_sessions
            SET revoked_at = COALESCE(revoked_at, now())
            WHERE family_id = $1
            "#,
        )
        .bind(family_id)
        .execute(&mut *tx)
        .await?;
        tx.commit().await?;
        return Err(PersistenceError::TokenReuseDetected);
    }

    if expires_at <= OffsetDateTime::now_utc() {
        return Err(PersistenceError::InvalidRefreshToken);
    }

    sqlx::query("UPDATE refresh_sessions SET rotated_at = now() WHERE id = $1")
        .bind(session_id)
        .execute(&mut *tx)
        .await?;

    let new_session_id = Uuid::now_v7();
    let new_expires_at = OffsetDateTime::now_utc() + Duration::days(refresh_ttl_days);
    sqlx::query(
        r#"
        INSERT INTO refresh_sessions (id, user_id, device_id, family_id, token_hash, expires_at)
        VALUES ($1, $2, $3, $4, $5, $6)
        "#,
    )
    .bind(new_session_id)
    .bind(user_id)
    .bind(device_id)
    .bind(family_id)
    .bind(new_token_hash)
    .bind(new_expires_at)
    .execute(&mut *tx)
    .await?;

    sqlx::query("UPDATE devices SET last_seen_at = now() WHERE id = $1")
        .bind(device_id)
        .execute(&mut *tx)
        .await?;

    tx.commit().await?;
    Ok(RotationOutcome { user_id, device_id })
}

pub async fn revoke_device_sessions(
    pool: &PgPool,
    user_id: Uuid,
    device_id: Uuid,
) -> Result<(), PersistenceError> {
    sqlx::query(
        r#"
        UPDATE refresh_sessions
        SET revoked_at = COALESCE(revoked_at, now())
        WHERE user_id = $1 AND device_id = $2
        "#,
    )
    .bind(user_id)
    .bind(device_id)
    .execute(pool)
    .await?;
    Ok(())
}

pub async fn list_identity_providers(
    pool: &PgPool,
    user_id: Uuid,
) -> Result<Vec<String>, PersistenceError> {
    let providers = sqlx::query_scalar::<_, String>(
        r#"
        SELECT DISTINCT provider
        FROM auth_identities
        WHERE user_id = $1
        ORDER BY provider
        "#,
    )
    .bind(user_id)
    .fetch_all(pool)
    .await?;
    Ok(providers)
}

pub async fn list_user_devices(
    pool: &PgPool,
    user_id: Uuid,
) -> Result<Vec<DeviceInfo>, PersistenceError> {
    let devices = sqlx::query_as::<_, DeviceInfo>(
        r#"
        SELECT id, name, platform, app_version, last_seen_at, revoked_at, created_at
        FROM devices
        WHERE user_id = $1
        ORDER BY last_seen_at DESC
        "#,
    )
    .bind(user_id)
    .fetch_all(pool)
    .await?;
    Ok(devices)
}

pub async fn revoke_device(
    pool: &PgPool,
    user_id: Uuid,
    device_id: Uuid,
) -> Result<bool, PersistenceError> {
    let mut tx = pool.begin().await?;
    let res = sqlx::query(
        r#"
        UPDATE devices
        SET revoked_at = COALESCE(revoked_at, now())
        WHERE id = $1 AND user_id = $2
        "#,
    )
    .bind(device_id)
    .bind(user_id)
    .execute(&mut *tx)
    .await?;

    if res.rows_affected() == 0 {
        return Ok(false);
    }

    sqlx::query(
        r#"
        UPDATE refresh_sessions
        SET revoked_at = COALESCE(revoked_at, now())
        WHERE user_id = $1 AND device_id = $2
        "#,
    )
    .bind(user_id)
    .bind(device_id)
    .execute(&mut *tx)
    .await?;

    tx.commit().await?;
    Ok(true)
}

async fn insert_identity(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    provider: &str,
    provider_subject: &str,
) -> Result<(), PersistenceError> {
    sqlx::query(
        r#"
        INSERT INTO auth_identities (id, user_id, provider, provider_subject, password_hash)
        VALUES ($1, $2, $3, $4, NULL)
        ON CONFLICT (provider, provider_subject) DO NOTHING
        "#,
    )
    .bind(Uuid::now_v7())
    .bind(user_id)
    .bind(provider)
    .bind(provider_subject)
    .execute(&mut **tx)
    .await?;
    Ok(())
}

async fn insert_personal_workspace(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
) -> Result<(), PersistenceError> {
    let workspace_id = Uuid::now_v7();
    sqlx::query(
        r#"
        INSERT INTO workspaces (id, kind, name, icon_key, owner_user_id)
        VALUES ($1, $2, 'Personal', 'person', $3)
        "#,
    )
    .bind(workspace_id)
    .bind(WorkspaceKind::Personal.as_str())
    .bind(user_id)
    .execute(&mut **tx)
    .await?;

    sqlx::query(
        r#"
        INSERT INTO workspace_members (id, workspace_id, user_id, role, status)
        VALUES ($1, $2, $3, $4, 'active')
        "#,
    )
    .bind(Uuid::now_v7())
    .bind(workspace_id)
    .bind(user_id)
    .bind(WorkspaceRole::Owner.as_str())
    .execute(&mut **tx)
    .await?;
    Ok(())
}

async fn upsert_device(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    device: &NewDeviceInput,
) -> Result<(), PersistenceError> {
    let owned = sqlx::query_scalar::<_, Uuid>(
        r#"
        INSERT INTO devices (id, user_id, name, platform, app_version, last_seen_at, revoked_at)
        VALUES ($1, $2, $3, $4, $5, now(), NULL)
        ON CONFLICT (id) DO UPDATE
        SET name = EXCLUDED.name,
            platform = EXCLUDED.platform,
            app_version = EXCLUDED.app_version,
            last_seen_at = now(),
            revoked_at = NULL
        WHERE devices.user_id = $2
        RETURNING id
        "#,
    )
    .bind(device.id)
    .bind(user_id)
    .bind(&device.name)
    .bind(&device.platform)
    .bind(&device.app_version)
    .fetch_optional(&mut **tx)
    .await?;
    if owned.is_none() {
        // A client-supplied device id already belongs to another account.
        return Err(PersistenceError::InvalidCredentials);
    }
    Ok(())
}

fn is_unique_violation(err: &sqlx::Error) -> bool {
    err.as_database_error()
        .and_then(|db| db.code())
        .is_some_and(|code| code == "23505")
}
