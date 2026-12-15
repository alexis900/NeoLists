//! Client for NeoID's internal email gateway.
//!
//! NeoList owns the invitation flow but delegates SMTP/OAuth2 delivery to
//! NeoID, so credentials and templates live in one service.

use std::time::Duration;

use serde::Serialize;

/// Failure while asking NeoID to deliver an email.
#[derive(Debug, thiserror::Error)]
pub enum MailGatewayError {
    /// The request could not be built or sent.
    #[error("email gateway request failed: {0}")]
    Http(#[from] reqwest::Error),
    /// NeoID rejected the message.
    #[error("email gateway returned {0}")]
    Status(reqwest::StatusCode),
}

/// Authenticated client for `POST /v1/internal/email`.
#[derive(Clone)]
pub struct MailGateway {
    base_url: String,
    token: String,
    http: reqwest::Client,
}

#[derive(Serialize)]
struct GatewayRequest<'a> {
    to: &'a str,
    template: &'a str,
    locale: &'a str,
    variables: GatewayVariables<'a>,
}

#[derive(Serialize)]
struct GatewayVariables<'a> {
    workspace: &'a str,
    inviter: &'a str,
    code: &'a str,
    expires: &'a str,
}

impl MailGateway {
    /// Builds the client. The base URL should be the NeoID issuer origin.
    pub fn new(
        base_url: impl Into<String>,
        token: impl Into<String>,
        insecure_tls: bool,
        ca_cert_pem: Option<Vec<u8>>,
    ) -> Result<Self, reqwest::Error> {
        let mut builder = reqwest::Client::builder()
            .timeout(Duration::from_secs(10))
            .redirect(reqwest::redirect::Policy::none())
            .danger_accept_invalid_certs(insecure_tls);
        if let Some(pem) = ca_cert_pem.as_ref() {
            builder = builder.add_root_certificate(reqwest::Certificate::from_pem(pem)?);
        }
        let http = builder.build()?;
        Ok(Self {
            base_url: base_url.into().trim_end_matches('/').to_owned(),
            token: token.into(),
            http,
        })
    }

    /// Sends the workspace-invitation template.
    pub async fn send_workspace_invitation(
        &self,
        to: &str,
        workspace: &str,
        inviter: &str,
        code: &str,
        expires: &str,
        locale: &str,
    ) -> Result<(), MailGatewayError> {
        let response = self
            .http
            .post(format!("{}/v1/internal/email", self.base_url))
            .bearer_auth(&self.token)
            .json(&GatewayRequest {
                to,
                template: "workspace_invitation",
                locale,
                variables: GatewayVariables {
                    workspace,
                    inviter,
                    code,
                    expires,
                },
            })
            .send()
            .await?;
        let status = response.status();
        if status.is_success() {
            Ok(())
        } else {
            Err(MailGatewayError::Status(status))
        }
    }
}
