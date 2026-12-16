//! Server-served help documents (Markdown) in Spanish and English so their
//! wording can be updated without shipping a new Android build.

use axum::{
    extract::{Query, State},
    http::{header, HeaderMap, HeaderValue},
    response::{IntoResponse, Response},
};
use serde::Deserialize;

use crate::state::AppState;

const EMBEDDED_HELP_ES: &str = include_str!("../../../../help/es.md");
const EMBEDDED_HELP_EN: &str = include_str!("../../../../help/en.md");
const MAX_HELP_BYTES: u64 = 512 * 1024;

#[derive(Debug, Default, Deserialize)]
pub struct HelpQuery {
    pub lang: Option<String>,
}

fn normalize_lang(raw: Option<&str>) -> &'static str {
    if raw.is_some_and(|value| value.trim().to_ascii_lowercase().starts_with("es")) {
        "es"
    } else {
        "en"
    }
}

async fn read_help_file(state: &AppState, lang: &str) -> Option<String> {
    let dir = state.config.help_dir.as_ref()?;
    let path = dir.join(format!("{lang}.md"));
    let meta = tokio::fs::metadata(&path).await;
    if meta
        .as_ref()
        .map(|m| m.len() > MAX_HELP_BYTES)
        .unwrap_or(false)
    {
        tracing::warn!(?path, "help file is too large; using embedded copy");
        return None;
    }
    match tokio::fs::read_to_string(&path).await {
        Ok(contents) => Some(contents),
        Err(error) => {
            tracing::warn!(?path, %error, "help file unavailable; using embedded copy");
            None
        }
    }
}

pub async fn get_help(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<HelpQuery>,
) -> Response {
    let accept_language = headers
        .get(header::ACCEPT_LANGUAGE)
        .and_then(|value| value.to_str().ok());
    let lang = normalize_lang(query.lang.as_deref().or(accept_language));
    let body = match read_help_file(&state, lang).await {
        Some(body) => body,
        None if lang == "en" => EMBEDDED_HELP_EN.to_owned(),
        None => EMBEDDED_HELP_ES.to_owned(),
    };

    let mut response = body.into_response();
    response.headers_mut().insert(
        header::CONTENT_TYPE,
        HeaderValue::from_static("text/markdown; charset=utf-8"),
    );
    response
        .headers_mut()
        .insert(header::CONTENT_LANGUAGE, HeaderValue::from_static(lang));
    response
        .headers_mut()
        .insert(header::CACHE_CONTROL, HeaderValue::from_static("no-cache"));
    response
}
