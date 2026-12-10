use std::collections::HashMap;
use std::sync::{Mutex, MutexGuard};
use std::time::{Duration, Instant};

use axum::body::Bytes;
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use neolist_auth::{sha256_hex, NeoIdError};
use sqlx::PgPool;
use uuid::Uuid;

use crate::{error::ApiError, state::AppState};

/// How long a proxied picture is reused before NeoID is asked again.
const CACHE_TTL: Duration = Duration::from_secs(300);
/// Upper bound of cached pictures; each one is at most 2 MiB.
const MAX_ENTRIES: usize = 64;

/// Pictures proxied from NeoID, kept in memory for a few minutes.
///
/// The app fetches the same member picture from several screens, and each miss
/// costs a full download from NeoID, so a short cache removes most of them.
#[derive(Clone)]
pub struct AvatarCache {
    ttl: Duration,
    max_entries: usize,
    entries: std::sync::Arc<Mutex<HashMap<String, CachedAvatar>>>,
}

struct CachedAvatar {
    content_type: String,
    etag: String,
    bytes: Bytes,
    stored_at: Instant,
}

impl Default for AvatarCache {
    fn default() -> Self {
        Self::new(CACHE_TTL, MAX_ENTRIES)
    }
}

impl AvatarCache {
    pub fn new(ttl: Duration, max_entries: usize) -> Self {
        Self {
            ttl,
            max_entries: max_entries.max(1),
            entries: std::sync::Arc::new(Mutex::new(HashMap::new())),
        }
    }

    fn lock(&self) -> MutexGuard<'_, HashMap<String, CachedAvatar>> {
        // A panic while holding the lock must not make every avatar fail.
        self.entries
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    fn get(&self, url: &str) -> Option<(String, String, Bytes)> {
        let mut entries = self.lock();
        let entry = entries.get(url)?;
        if entry.stored_at.elapsed() >= self.ttl {
            entries.remove(url);
            return None;
        }
        Some((
            entry.content_type.clone(),
            entry.etag.clone(),
            entry.bytes.clone(),
        ))
    }

    fn put(&self, url: &str, content_type: String, etag: String, bytes: Bytes) {
        let mut entries = self.lock();
        entries.retain(|_, entry| entry.stored_at.elapsed() < self.ttl);
        while entries.len() >= self.max_entries {
            let oldest = entries
                .iter()
                .min_by_key(|(_, entry)| entry.stored_at)
                .map(|(key, _)| key.clone());
            match oldest {
                Some(key) => {
                    entries.remove(&key);
                }
                None => break,
            }
        }
        entries.insert(
            url.to_string(),
            CachedAvatar {
                content_type,
                etag,
                bytes,
                stored_at: Instant::now(),
            },
        );
    }
}

/// Proxies a NeoID profile image, reusing the bytes while they are fresh.
///
/// The URL stored on the user is what identifies the picture: NeoID rotates it
/// when the picture changes, so a stale URL means NeoID answers 404. In that
/// case the stored value is dropped and the account falls back to initials
/// until the next NeoID login refreshes it.
pub async fn proxy_avatar(
    state: &AppState,
    user_id: Uuid,
    avatar_url: Option<String>,
    headers: &HeaderMap,
) -> Result<Response, ApiError> {
    let Some(neoid) = state.neoid.as_ref() else {
        return Err(ApiError::new(
            StatusCode::NOT_FOUND,
            "NEODID_DISABLED",
            "NeoID authentication is not configured on this server",
        ));
    };
    let Some(url) = avatar_url else {
        return Err(ApiError::new(
            StatusCode::NOT_FOUND,
            "AVATAR_NOT_FOUND",
            "this account has no profile image",
        ));
    };

    let etag = avatar_etag(&url);
    let revalidated = if_none_match(headers, &etag);

    if let Some((content_type, cached_etag, bytes)) = state.avatars.get(&url) {
        state.metrics.record_avatar_cache(true);
        return Ok(if revalidated {
            not_modified(&cached_etag)
        } else {
            avatar_response(content_type, cached_etag, bytes)
        });
    }

    state.metrics.record_avatar_cache(false);
    match neoid.fetch_avatar(&url).await {
        Ok((content_type, bytes)) => {
            let bytes = Bytes::from(bytes);
            state
                .avatars
                .put(&url, content_type.clone(), etag.clone(), bytes.clone());
            Ok(if revalidated {
                not_modified(&etag)
            } else {
                avatar_response(content_type, etag, bytes)
            })
        }
        Err(NeoIdError::NotFound) => {
            clear_avatar_url(&state.pool, user_id).await;
            Err(ApiError::new(
                StatusCode::NOT_FOUND,
                "AVATAR_NOT_FOUND",
                "this account has no profile image",
            ))
        }
        Err(error) => {
            tracing::warn!("cannot fetch the NeoID avatar: {error}");
            Err(ApiError::new(
                StatusCode::BAD_GATEWAY,
                "AVATAR_UNAVAILABLE",
                "the profile image is not available",
            ))
        }
    }
}

async fn clear_avatar_url(pool: &PgPool, user_id: Uuid) {
    let result =
        sqlx::query("UPDATE users SET avatar_url = NULL, updated_at = now() WHERE id = $1")
            .bind(user_id)
            .execute(pool)
            .await;
    if let Err(error) = result {
        tracing::warn!("cannot clear the stale NeoID avatar url: {error}");
    }
}

/// NeoID names each picture after its content, so the URL identifies the bytes.
fn avatar_etag(url: &str) -> String {
    format!("\"{}\"", &sha256_hex(url)[..32])
}

fn if_none_match(headers: &HeaderMap, etag: &str) -> bool {
    headers
        .get(header::IF_NONE_MATCH)
        .and_then(|value| value.to_str().ok())
        .map(|value| value.split(',').any(|candidate| candidate.trim() == etag))
        .unwrap_or(false)
}

fn not_modified(etag: &str) -> Response {
    let etag =
        HeaderValue::from_str(etag).unwrap_or_else(|_| HeaderValue::from_static("\"stale\""));
    (
        StatusCode::NOT_MODIFIED,
        [
            (header::ETAG, etag),
            (
                header::CACHE_CONTROL,
                HeaderValue::from_static("private, max-age=300"),
            ),
        ],
    )
        .into_response()
}

fn avatar_response(content_type: String, etag: String, bytes: Bytes) -> Response {
    let content_type = HeaderValue::from_str(&content_type)
        .unwrap_or_else(|_| HeaderValue::from_static("application/octet-stream"));
    let etag =
        HeaderValue::from_str(&etag).unwrap_or_else(|_| HeaderValue::from_static("\"stale\""));
    (
        StatusCode::OK,
        [
            (header::CONTENT_TYPE, content_type),
            (
                header::CACHE_CONTROL,
                HeaderValue::from_static("private, max-age=300"),
            ),
            (header::ETAG, etag),
        ],
        bytes,
    )
        .into_response()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn bytes(value: &[u8]) -> Bytes {
        Bytes::copy_from_slice(value)
    }

    #[test]
    fn returns_a_stored_picture() {
        let cache = AvatarCache::new(Duration::from_secs(60), 4);
        cache.put(
            "https://id/avatars/a",
            "image/png".into(),
            "\"a\"".into(),
            bytes(b"png"),
        );

        let (content_type, etag, stored) = cache.get("https://id/avatars/a").expect("cached");
        assert_eq!(content_type, "image/png");
        assert_eq!(etag, "\"a\"");
        assert_eq!(&stored[..], b"png");
    }

    #[test]
    fn forgets_expired_pictures() {
        let cache = AvatarCache::new(Duration::ZERO, 4);
        cache.put(
            "https://id/avatars/a",
            "image/png".into(),
            "\"a\"".into(),
            bytes(b"png"),
        );

        assert!(cache.get("https://id/avatars/a").is_none());
    }

    #[test]
    fn keeps_the_cache_bounded() {
        let cache = AvatarCache::new(Duration::from_secs(60), 2);
        for token in ["a", "b", "c"] {
            let url = format!("https://id/avatars/{token}");
            cache.put(
                &url,
                "image/png".into(),
                format!("\"{token}\""),
                bytes(b"png"),
            );
        }

        assert_eq!(cache.lock().len(), 2);
    }

    #[test]
    fn etag_tracks_the_url() {
        assert_ne!(
            avatar_etag("https://id/avatars/OldToken"),
            avatar_etag("https://id/avatars/NewToken")
        );
        assert_eq!(
            avatar_etag("https://id/avatars/Token"),
            avatar_etag("https://id/avatars/Token")
        );
    }
}
