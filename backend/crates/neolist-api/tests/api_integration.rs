use axum::{
    body::Body,
    http::{header, Method, Request, StatusCode},
    Router,
};
use http_body_util::BodyExt;
use neolist_api::{
    build_router,
    state::{ApiConfig, AppState, RegistrationMode},
};
use neolist_auth::{JwtService, LocalPasswordProvider};
use serde_json::{json, Value};
use sqlx::postgres::PgPoolOptions;
use tower::ServiceExt;
use uuid::Uuid;

async fn setup_app() -> Option<Router> {
    let _ = tracing_subscriber::fmt()
        .with_env_filter("neolist_api=debug,neolist_sync=debug,sqlx=info")
        .try_init();
    let Ok(db_url) = std::env::var("NEOLIST_TEST_DATABASE_URL") else {
        eprintln!("Skipping integration test: NEOLIST_TEST_DATABASE_URL not set");
        return None;
    };

    let pool = PgPoolOptions::new()
        .max_connections(5)
        .connect(&db_url)
        .await
        .expect("connect test postgres");

    sqlx::migrate!("../../migrations")
        .run(&pool)
        .await
        .expect("run migrations");

    // Truncate tables for test isolation
    sqlx::query(
        "TRUNCATE users, auth_identities, devices, refresh_sessions, workspaces, workspace_members, invitations, tasks, lists, list_items, sync_operation_ledger RESTART IDENTITY CASCADE",
    )
    .execute(&pool)
    .await
    .expect("truncate tables");

    let state = AppState {
        pool,
        jwt: JwtService::new(
            "integration-test-secret-32-bytes!",
            "neolist-test".into(),
            900,
        ),
        password_provider: LocalPasswordProvider,
        config: ApiConfig {
            registration_mode: RegistrationMode::Open,
            refresh_token_ttl_days: 30,
            max_sync_batch_size: 100,
        },
        neoid: None,
    };

    Some(build_router(state))
}

async fn json_req(
    app: &Router,
    method: Method,
    uri: &str,
    token: Option<&str>,
    body: Option<Value>,
) -> (StatusCode, Value) {
    let mut builder = Request::builder().method(method).uri(uri);
    if let Some(tok) = token {
        builder = builder.header(header::AUTHORIZATION, format!("Bearer {tok}"));
    }
    let req = match body {
        Some(val) => builder
            .header(header::CONTENT_TYPE, "application/json")
            .body(Body::from(val.to_string()))
            .unwrap(),
        None => builder.body(Body::empty()).unwrap(),
    };
    let resp = app.clone().oneshot(req).await.unwrap();
    let status = resp.status();
    let bytes = resp.into_body().collect().await.unwrap().to_bytes();
    let parsed = if bytes.is_empty() {
        Value::Null
    } else {
        serde_json::from_slice(&bytes).unwrap_or(Value::Null)
    };
    (status, parsed)
}

async fn register_user(app: &Router, email: &str, name: &str) -> (Uuid, Uuid, String, String) {
    let device_id = Uuid::now_v7();
    let (status, body) = json_req(
        app,
        Method::POST,
        "/v1/auth/register",
        None,
        Some(json!({
            "email": email,
            "password": "super-secret-password",
            "display_name": name,
            "device": {
                "id": device_id,
                "name": "Test Android",
                "platform": "android",
                "app_version": "0.1.0"
            }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED, "register failed: {body}");
    let user_id = Uuid::parse_str(body["user"]["id"].as_str().unwrap()).unwrap();
    let access = body["tokens"]["access_token"].as_str().unwrap().to_string();
    let refresh = body["tokens"]["refresh_token"]
        .as_str()
        .unwrap()
        .to_string();
    (user_id, device_id, access, refresh)
}

#[tokio::test]
async fn full_couple_sync_isolation_and_conflict_flow() {
    let Some(app) = setup_app().await else {
        return;
    };

    // 1. Register Alex and Sam independently
    let (alex_id, alex_dev, alex_tok, alex_rt) =
        register_user(&app, "alex@example.com", "Alex").await;
    let (sam_id, sam_dev, sam_tok, _) = register_user(&app, "sam@example.com", "Sam").await;

    // Both get their own personal workspace automatically
    let (s, alex_ws) = json_req(&app, Method::GET, "/v1/workspaces", Some(&alex_tok), None).await;
    assert_eq!(s, StatusCode::OK);
    let alex_personal_id = alex_ws["workspaces"][0]["id"].as_str().unwrap().to_string();

    let (_, sam_ws) = json_req(&app, Method::GET, "/v1/workspaces", Some(&sam_tok), None).await;
    let sam_personal_id = sam_ws["workspaces"][0]["id"].as_str().unwrap().to_string();
    assert_ne!(alex_personal_id, sam_personal_id);

    // 2. Personal workspace isolation: Sam cannot invite to personal workspace, nor push to Alex's personal workspace
    let (s, _) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{sam_personal_id}/invitations"),
        Some(&sam_tok),
        Some(json!({ "role": "member" })),
    )
    .await;
    assert_eq!(s, StatusCode::FORBIDDEN);

    let (s, push_res) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&sam_tok),
        Some(json!({
            "device_id": sam_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": alex_personal_id,
                "entity_type": "task",
                "entity_id": Uuid::now_v7(),
                "op_type": "create",
                "base_version": null,
                "payload": { "title": "Intruder task" }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(push_res["results"][0]["status"], "rejected");
    assert_eq!(
        push_res["results"][0]["error_code"],
        "WORKSPACE_ACCESS_REVOKED"
    );

    // 3. Alex creates a shared workspace "Home" and invites Sam
    let home_ws_id = Uuid::now_v7();
    let (s, home_ws) = json_req(
        &app,
        Method::POST,
        "/v1/workspaces",
        Some(&alex_tok),
        Some(json!({ "id": home_ws_id, "name": "Home", "icon_key": "home" })),
    )
    .await;
    assert_eq!(s, StatusCode::CREATED);
    assert_eq!(home_ws["kind"], "shared");

    let (s, inv) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{home_ws_id}/invitations"),
        Some(&alex_tok),
        Some(json!({ "role": "member" })),
    )
    .await;
    assert_eq!(s, StatusCode::CREATED);
    let invite_code = inv["invite_code"].as_str().unwrap().to_string();

    let (s, joined) = json_req(
        &app,
        Method::POST,
        "/v1/invitations/accept",
        Some(&sam_tok),
        Some(json!({ "invite_code": invite_code })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(joined["id"], home_ws_id.to_string());

    // 4. Alex creates a shared shopping list + item AND a shared task offline, pushes with idempotency
    let list_id = Uuid::now_v7();
    let item_id = Uuid::now_v7();
    let task_id = Uuid::now_v7();
    let op1 = Uuid::now_v7();
    let op2 = Uuid::now_v7();
    let op3 = Uuid::now_v7();

    let push_body = json!({
        "device_id": alex_dev,
        "operations": [
            {
                "operation_id": op1,
                "workspace_id": home_ws_id,
                "entity_type": "list",
                "entity_id": list_id,
                "op_type": "create",
                "base_version": null,
                "payload": { "title": "Weekly Groceries", "kind": "shopping" }
            },
            {
                "operation_id": op2,
                "workspace_id": home_ws_id,
                "entity_type": "list_item",
                "entity_id": item_id,
                "op_type": "create",
                "base_version": null,
                "payload": { "list_id": list_id, "label": "Oat Milk", "quantity_text": "2 L" }
            },
            {
                "operation_id": op3,
                "workspace_id": home_ws_id,
                "entity_type": "task",
                "entity_id": task_id,
                "op_type": "create",
                "base_version": null,
                "payload": { "title": "Pay electricity bill", "assigned_to_user_id": sam_id }
            }
        ]
    });

    let (s, r1) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(push_body.clone()),
    )
    .await;
    assert_eq!(s, StatusCode::OK, "sync push failed: {r1}");
    assert_eq!(r1["results"][0]["status"], "applied");
    assert_eq!(r1["results"][1]["status"], "applied");
    assert_eq!(r1["results"][2]["status"], "applied");

    // Retry same push batch -> idempotent replay returns identical version & seq
    let (s, r2) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(push_body),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(
        r2["results"][2]["server_seq"],
        r1["results"][2]["server_seq"]
    );

    // 5. Sam pulls deltas and sees shared list, item, and task (and NOT Alex's personal workspace)
    let (s, sam_pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(sam_pull["changes"]["lists"].as_array().unwrap().len(), 1);
    assert_eq!(
        sam_pull["changes"]["list_items"].as_array().unwrap().len(),
        1
    );
    assert_eq!(sam_pull["changes"]["tasks"].as_array().unwrap().len(), 1);

    // 6. Concurrent edits on the same task: Alex sets priority=high (v1->v2), Sam edits notes with stale base_version=1
    let (s, _) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": home_ws_id,
                "entity_type": "task",
                "entity_id": task_id,
                "op_type": "update",
                "base_version": 1,
                "payload": { "priority": "high" }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);

    let (s, sam_conflict_push) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&sam_tok),
        Some(json!({
            "device_id": sam_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": home_ws_id,
                "entity_type": "task",
                "entity_id": task_id,
                "op_type": "update",
                "base_version": 1,
                "payload": { "notes": "Due before Friday" }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(
        sam_conflict_push["results"][0]["status"],
        "conflict_resolved"
    );
    let merged_task = &sam_conflict_push["results"][0]["conflict"]["server_entity"];
    assert_eq!(merged_task["priority"], "high");
    assert_eq!(merged_task["notes"], "Due before Friday");
    assert_eq!(merged_task["version"], 3);

    // 7. Refresh token rotation + reuse detection
    let (s, rotated) = json_req(
        &app,
        Method::POST,
        "/v1/auth/refresh",
        None,
        Some(json!({ "refresh_token": alex_rt, "device_id": alex_dev })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let new_rt = rotated["refresh_token"].as_str().unwrap();

    // Replay old refresh token -> triggers family revocation
    let (s, _) = json_req(
        &app,
        Method::POST,
        "/v1/auth/refresh",
        None,
        Some(json!({ "refresh_token": alex_rt, "device_id": alex_dev })),
    )
    .await;
    assert_eq!(s, StatusCode::UNAUTHORIZED);

    // Even the rotated token from that compromised family is now revoked
    let (s, _) = json_req(
        &app,
        Method::POST,
        "/v1/auth/refresh",
        None,
        Some(json!({ "refresh_token": new_rt, "device_id": alex_dev })),
    )
    .await;
    assert_eq!(s, StatusCode::UNAUTHORIZED);

    // 8. Member removal -> Sam sees revoked_workspace_ids on pull and loses access
    let (s, _) = json_req(
        &app,
        Method::DELETE,
        &format!("/v1/workspaces/{home_ws_id}/members/{sam_id}"),
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::NO_CONTENT);

    let sam_cursor = sam_pull["next_cursor"].as_i64().unwrap();
    let (s, sam_pull_after) = json_req(
        &app,
        Method::GET,
        &format!("/v1/sync/pull?cursor={sam_cursor}"),
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let revoked = sam_pull_after["revoked_workspace_ids"].as_array().unwrap();
    assert!(revoked.iter().any(|v| v == &json!(home_ws_id.to_string())));

    // 9. Syncable preferences are per user and validated.
    let (s, prefs) = json_req(&app, Method::GET, "/v1/preferences", Some(&alex_tok), None).await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(prefs["theme"], "system");

    let (s, prefs) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark" })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(prefs["theme"], "dark");

    let (s, sam_prefs) = json_req(&app, Method::GET, "/v1/preferences", Some(&sam_tok), None).await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(sam_prefs["theme"], "system");

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "neon" })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    let _ = alex_id;
}
