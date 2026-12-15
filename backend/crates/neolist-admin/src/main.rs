//! Rescue tool for a deployment where nobody can sign in.
//!
//! It talks to PostgreSQL directly, so it works even when the HTTP API is down.
//! The password it issues only matters while `NEOLIST_AUTH_MODE` is `both` or
//! `local`; with `neoid` the app never shows the form.

#![forbid(unsafe_code)]

use std::env;

use neolist_auth::LocalPasswordProvider;
use rand::distributions::{Alphanumeric, DistString};
use sqlx::postgres::{PgPool, PgPoolOptions};
use uuid::Uuid;

const USAGE: &str = "\
neolist-admin, break-glass tool for NeoList

Usage:
  neolist-admin list                     list accounts and their providers
  neolist-admin set-password <email>     issue a local password and print it once
  neolist-admin audit [limit]            recent audit events (default 50)

Reads NEOLIST_DATABASE_URL, for example:
  postgres://neolist:secret@localhost:5432/neolist

With NEOLIST_AUTH_MODE=neoid the login form is hidden, so also set
NEOLIST_AUTH_MODE=both and recreate the container before using the password.";

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut args = env::args().skip(1);
    let command = args.next().unwrap_or_else(|| "help".to_string());

    match command.as_str() {
        "help" | "-h" | "--help" => {
            println!("{USAGE}");
            return Ok(());
        }
        "list" | "set-password" | "audit" => {}
        other => return Err(format!("unknown command: {other}\n\n{USAGE}").into()),
    }

    let email = if command == "set-password" {
        Some(args.next().ok_or("set-password needs the account email")?)
    } else {
        None
    };

    let audit_limit = if command == "audit" {
        args.next()
            .and_then(|value| value.parse::<i64>().ok())
            .unwrap_or(50)
            .clamp(1, 500)
    } else {
        0
    };

    let database_url =
        env::var("NEOLIST_DATABASE_URL").map_err(|_| "NEOLIST_DATABASE_URL is not set")?;
    let pool = PgPoolOptions::new()
        .max_connections(2)
        .connect(&database_url)
        .await?;

    match (email, command.as_str()) {
        (Some(email), _) => issue_password(&pool, &email).await?,
        (None, "audit") => list_audit(&pool, audit_limit).await?,
        (None, _) => list_accounts(&pool).await?,
    }
    Ok(())
}

async fn list_accounts(pool: &PgPool) -> Result<(), Box<dyn std::error::Error>> {
    let rows = sqlx::query_as::<_, (Option<String>, String, Option<String>)>(
        r#"
        SELECT u.email, u.status,
               (SELECT string_agg(ai.provider, ', ' ORDER BY ai.provider)
                  FROM auth_identities ai WHERE ai.user_id = u.id)
        FROM users u
        ORDER BY u.created_at
        "#,
    )
    .fetch_all(pool)
    .await?;

    if rows.is_empty() {
        println!("no accounts");
        return Ok(());
    }
    for (email, status, providers) in rows {
        println!(
            "{:<40} {:<9} {}",
            email.unwrap_or_else(|| "<no email>".to_string()),
            status,
            providers.unwrap_or_else(|| "no providers".to_string())
        );
    }
    Ok(())
}

async fn issue_password(pool: &PgPool, email: &str) -> Result<(), Box<dyn std::error::Error>> {
    let email = email.trim().to_lowercase();
    let account = sqlx::query_as::<_, (Uuid, String)>(
        "SELECT id, status FROM users WHERE lower(email) = lower($1)",
    )
    .bind(&email)
    .fetch_optional(pool)
    .await?;
    let Some((user_id, status)) = account else {
        return Err(format!("no account with email {email}").into());
    };
    if status != "active" {
        return Err(format!("account {email} is {status}; reactivate it first").into());
    }

    let password = generate_password();
    let password_hash = LocalPasswordProvider.hash_password(&password)?;

    let existing: Option<Uuid> = sqlx::query_scalar(
        "SELECT id FROM auth_identities WHERE user_id = $1 AND provider = 'local_password'",
    )
    .bind(user_id)
    .fetch_optional(pool)
    .await?;

    match existing {
        Some(identity_id) => {
            sqlx::query(
                "UPDATE auth_identities
                    SET password_hash = $2, updated_at = now()
                  WHERE id = $1",
            )
            .bind(identity_id)
            .bind(&password_hash)
            .execute(pool)
            .await?;
        }
        None => {
            sqlx::query(
                "INSERT INTO auth_identities (id, user_id, provider, provider_subject, password_hash)
                 VALUES ($1, $2, 'local_password', $3, $4)",
            )
            .bind(Uuid::now_v7())
            .bind(user_id)
            .bind(&email)
            .bind(&password_hash)
            .execute(pool)
            .await?;
        }
    }

    // A rescue password reset must invalidate any existing session for the account.
    sqlx::query("UPDATE devices SET revoked_at = now() WHERE user_id = $1 AND revoked_at IS NULL")
        .bind(user_id)
        .execute(pool)
        .await?;
    sqlx::query(
        "UPDATE refresh_sessions SET revoked_at = now() WHERE user_id = $1 AND revoked_at IS NULL",
    )
    .bind(user_id)
    .execute(pool)
    .await?;

    println!("password for {email}: {password}");
    println!("it works while NEOLIST_AUTH_MODE is both or local; change it after signing in");
    Ok(())
}

async fn list_audit(pool: &PgPool, limit: i64) -> Result<(), Box<dyn std::error::Error>> {
    let rows = sqlx::query_as::<
        _,
        (
            String,
            String,
            Option<String>,
            Option<String>,
            Option<String>,
        ),
    >(
        r#"
        SELECT to_char(e.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS'),
               e.action,
               u.email,
               e.target_type,
               e.ip
        FROM audit_events e
        LEFT JOIN users u ON u.id = e.actor_id
        ORDER BY e.created_at DESC
        LIMIT $1
        "#,
    )
    .bind(limit)
    .fetch_all(pool)
    .await?;

    if rows.is_empty() {
        println!("no audit events");
        return Ok(());
    }
    for (at, action, actor, target, ip) in rows {
        println!(
            "{at}  {:<24} {:<32} {:<10} {}",
            action,
            actor.unwrap_or_else(|| "<anonymous>".to_string()),
            target.unwrap_or_default(),
            ip.unwrap_or_default()
        );
    }
    Ok(())
}

/// 20 alphanumeric characters from the CSPRNG (~119 bits), short enough to type once.
fn generate_password() -> String {
    Alphanumeric.sample_string(&mut rand::thread_rng(), 20)
}

#[cfg(test)]
mod tests {
    use super::generate_password;

    #[test]
    fn generates_strong_distinct_passwords() {
        let first = generate_password();
        let second = generate_password();
        assert_eq!(first.len(), 20);
        assert!(first.chars().all(|c| c.is_ascii_alphanumeric()));
        assert_ne!(first, second);
    }
}
