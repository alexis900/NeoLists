use axum::{
    http::StatusCode,
    response::{IntoResponse, Response},
    Json,
};
use neolist_auth::AuthError;
use neolist_domain::DomainError;
use neolist_persistence::PersistenceError;
use serde::Serialize;

#[derive(Debug)]
pub struct ApiError {
    pub status: StatusCode,
    pub code: &'static str,
    pub message: String,
}

#[derive(Serialize)]
struct ErrorEnvelope {
    error: ErrorBody,
}

#[derive(Serialize)]
struct ErrorBody {
    code: &'static str,
    message: String,
}

impl ApiError {
    pub fn new(status: StatusCode, code: &'static str, message: impl Into<String>) -> Self {
        Self {
            status,
            code,
            message: message.into(),
        }
    }

    pub fn validation(msg: impl Into<String>) -> Self {
        Self::new(StatusCode::BAD_REQUEST, "VALIDATION_ERROR", msg)
    }

    pub fn unauthorized(code: &'static str, msg: impl Into<String>) -> Self {
        Self::new(StatusCode::UNAUTHORIZED, code, msg)
    }

    pub fn forbidden(code: &'static str, msg: impl Into<String>) -> Self {
        Self::new(StatusCode::FORBIDDEN, code, msg)
    }
}

impl IntoResponse for ApiError {
    fn into_response(self) -> Response {
        (
            self.status,
            Json(ErrorEnvelope {
                error: ErrorBody {
                    code: self.code,
                    message: self.message,
                },
            }),
        )
            .into_response()
    }
}

impl From<DomainError> for ApiError {
    fn from(err: DomainError) -> Self {
        match err {
            DomainError::Validation(m) => Self::validation(m),
            DomainError::Forbidden(m) => Self::forbidden("FORBIDDEN", m),
            DomainError::NotFound(m) => Self::new(StatusCode::NOT_FOUND, "NOT_FOUND", m),
            DomainError::Conflict(m) => Self::new(StatusCode::CONFLICT, "CONFLICT", m),
        }
    }
}

impl From<AuthError> for ApiError {
    fn from(err: AuthError) -> Self {
        match err {
            AuthError::InvalidCredentials => {
                Self::unauthorized("INVALID_CREDENTIALS", "invalid email or password")
            }
            AuthError::InvalidToken => {
                Self::unauthorized("INVALID_TOKEN", "invalid or expired access token")
            }
            AuthError::Validation(e) => e.into(),
            AuthError::Crypto(e) => {
                tracing::error!("auth crypto error: {e}");
                Self::new(
                    StatusCode::INTERNAL_SERVER_ERROR,
                    "INTERNAL_ERROR",
                    "authentication processing error",
                )
            }
        }
    }
}

impl From<PersistenceError> for ApiError {
    fn from(err: PersistenceError) -> Self {
        match err {
            PersistenceError::Domain(e) => e.into(),
            PersistenceError::EmailAlreadyExists => Self::new(
                StatusCode::CONFLICT,
                "EMAIL_ALREADY_EXISTS",
                "an account with that email already exists",
            ),
            PersistenceError::InvalidCredentials => {
                Self::unauthorized("INVALID_CREDENTIALS", "invalid email or password")
            }
            PersistenceError::InvalidRefreshToken => Self::unauthorized(
                "INVALID_REFRESH_TOKEN",
                "invalid or expired refresh token",
            ),
            PersistenceError::TokenReuseDetected => Self::unauthorized(
                "REFRESH_TOKEN_REUSED",
                "refresh token reuse detected; session revoked",
            ),
            PersistenceError::InvalidInvitation => Self::new(
                StatusCode::NOT_FOUND,
                "INVALID_INVITATION",
                "invitation is invalid, expired, or already used",
            ),
            PersistenceError::Database(e) => {
                tracing::error!("database error: {e}");
                Self::new(
                    StatusCode::INTERNAL_SERVER_ERROR,
                    "DATABASE_ERROR",
                    "internal database error",
                )
            }
        }
    }
}

impl From<sqlx::Error> for ApiError {
    fn from(err: sqlx::Error) -> Self {
        PersistenceError::Database(err).into()
    }
}
