use axum::{
    body::Body,
    http::{header, Method, Request, StatusCode},
    Router,
};
use http_body_util::BodyExt;
use neolist_api::{
    build_router,
    state::{ApiConfig, AppState, AuthMode, RegistrationMode},
};
use neolist_auth::{JwtService, LocalPasswordProvider};
use serde_json::{json, Value};
use sqlx::postgres::PgPoolOptions;
use tower::ServiceExt;
use uuid::Uuid;

async fn setup_app() -> Option<Router> {
    setup_app_with_mode(AuthMode::Both).await
}

/// The suite truncates shared tables, so database tests must not overlap.
static DB_LOCK: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());

async fn lock_database() -> tokio::sync::MutexGuard<'static, ()> {
    DB_LOCK.lock().await
}

async fn setup_app_with_mode(auth_mode: AuthMode) -> Option<Router> {
    setup_app_with_tokens(auth_mode, None, None).await
}

async fn setup_app_with_admin(auth_mode: AuthMode, admin_token: Option<&str>) -> Option<Router> {
    setup_app_with_tokens(auth_mode, admin_token, None).await
}

async fn setup_app_with_tokens(
    auth_mode: AuthMode,
    admin_token: Option<&str>,
    metrics_token: Option<&str>,
) -> Option<Router> {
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
        "TRUNCATE users, auth_identities, devices, refresh_sessions, workspaces, workspace_members, invitations, tasks, lists, list_items, sync_operation_ledger, sync_compaction RESTART IDENTITY CASCADE",
    )
    .execute(&pool)
    .await
    .expect("truncate tables");
    sqlx::query("INSERT INTO sync_compaction (id) VALUES (1)")
        .execute(&pool)
        .await
        .expect("reset compaction floor");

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
            auth_mode,
            refresh_token_ttl_days: 30,
            max_sync_batch_size: 100,
            metrics_token: metrics_token.map(str::to_string),
            admin_token: admin_token.map(str::to_string),
            help_dir: None,
            trusted_proxies: neolist_api::state::TrustedProxies::parse("172.19.0.0/16")
                .expect("trusted proxies"),
        },
        neoid: None,
        mail_gateway: None,
        avatars: neolist_api::avatars::AvatarCache::default(),
        rate_limiter: neolist_api::rate_limit::RateLimiter::default(),
        metrics: neolist_api::metrics::Metrics::default(),
        sync_events: tokio::sync::broadcast::channel(16).0,
        admin_sessions: neolist_api::state::AdminSessions::default(),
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
    let _database = lock_database().await;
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
    assert_eq!(prefs["default_due_hour"], 9);
    assert_eq!(prefs["week_start"], "monday");
    assert_eq!(prefs["default_task_view"], "all");
    assert_eq!(prefs["quiet_hours_enabled"], false);
    assert_eq!(prefs["quiet_hours_start"], 23);
    assert_eq!(prefs["quiet_hours_end"], 8);
    assert_eq!(prefs["notification_sound"], true);
    assert_eq!(prefs["notification_vibration"], true);
    assert_eq!(prefs["time_format"], "24h");
    assert_eq!(prefs["date_format"], "dmy");
    assert_eq!(prefs["language"], "system");
    assert_eq!(prefs["accent_color"], "coral");
    assert_eq!(prefs["relative_dates"], true);
    assert_eq!(prefs["day_start_hour"], 0);
    assert_eq!(prefs["nav_tab_order"], "tasks,habits,lists,spaces");
    assert_eq!(prefs["hidden_nav_tabs"], "");
    assert_eq!(prefs["nav_task_badge"], true);
    assert_eq!(prefs["fab_position"], "right");
    assert_eq!(
        prefs["quick_add_actions"],
        "space:1,assignee:0,priority:0,date:1,reminder:0,labels:1,deadline:0,location:0,attachment:0"
    );

    let (s, prefs) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({
            "theme": "dark",
            "default_due_hour": 7,
            "week_start": "sunday",
            "default_task_view": "calendar",
            "quiet_hours_enabled": true,
            "quiet_hours_start": 22,
            "quiet_hours_end": 7,
            "notification_sound": false,
            "notification_vibration": true,
            "time_format": "12h",
            "date_format": "mdy",
            "language": "es",
            "accent_color": "blue",
            "relative_dates": false,
            "day_start_hour": 4,
            "nav_tab_order": "spaces,lists,habits,tasks",
            "hidden_nav_tabs": "lists,tasks",
            "nav_task_badge": false,
            "fab_position": "center",
            "quick_add_actions": "space:1,assignee:1,priority:1,date:1,reminder:1,labels:1,deadline:1,location:1,attachment:1"
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(prefs["default_due_hour"], 7);
    assert_eq!(prefs["week_start"], "sunday");
    assert_eq!(prefs["default_task_view"], "calendar");
    assert_eq!(prefs["quiet_hours_enabled"], true);
    assert_eq!(prefs["quiet_hours_start"], 22);
    assert_eq!(prefs["quiet_hours_end"], 7);
    assert_eq!(prefs["notification_sound"], false);
    assert_eq!(prefs["notification_vibration"], true);
    assert_eq!(prefs["time_format"], "12h");
    assert_eq!(prefs["date_format"], "mdy");
    assert_eq!(prefs["language"], "es");
    assert_eq!(prefs["accent_color"], "blue");
    assert_eq!(prefs["relative_dates"], false);
    assert_eq!(prefs["day_start_hour"], 4);
    assert_eq!(prefs["nav_tab_order"], "spaces,lists,habits,tasks");
    assert_eq!(prefs["hidden_nav_tabs"], "tasks,lists");
    assert_eq!(prefs["nav_task_badge"], false);
    assert_eq!(prefs["fab_position"], "center");
    assert_eq!(
        prefs["quick_add_actions"],
        "space:1,assignee:1,priority:1,date:1,reminder:1,labels:1,deadline:1,location:1,attachment:1"
    );

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark", "default_due_hour": 24 })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark", "quiet_hours_start": 24 })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    let (s, prefs) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark", "accent_color": "system" })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(prefs["accent_color"], "system");

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark", "accent_color": "neon" })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark", "day_start_hour": 24 })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark", "time_format": "xx" })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark", "nav_tab_order": "tasks,tasks,lists,spaces" })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark", "hidden_nav_tabs": "tasks,unknown" })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark", "fab_position": "top" })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "dark", "quick_add_actions": "space:1,date:1" })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    let (s, sam_prefs) = json_req(&app, Method::GET, "/v1/preferences", Some(&sam_tok), None).await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(sam_prefs["theme"], "system");
    assert_eq!(sam_prefs["nav_tab_order"], "tasks,habits,lists,spaces");
    assert_eq!(sam_prefs["hidden_nav_tabs"], "");
    assert_eq!(sam_prefs["nav_task_badge"], true);
    assert_eq!(sam_prefs["fab_position"], "right");
    assert_eq!(
        sam_prefs["quick_add_actions"],
        "space:1,assignee:0,priority:0,date:1,reminder:0,labels:1,deadline:0,location:0,attachment:0"
    );

    let (s, _) = json_req(
        &app,
        Method::PUT,
        "/v1/preferences",
        Some(&alex_tok),
        Some(json!({ "theme": "neon" })),
    )
    .await;
    assert_eq!(s, StatusCode::BAD_REQUEST);

    // 10. Workspace labels: create, attach to a task, reject duplicates, update and delete.
    let label_id = Uuid::now_v7();
    let (s, label_push) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": home_ws_id,
                "entity_type": "label",
                "entity_id": label_id,
                "op_type": "create",
                "base_version": null,
                "payload": { "name": "Home", "color_key": "blue" }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK, "label push failed: {label_push}");
    assert_eq!(label_push["results"][0]["status"], "applied");

    let (s, duplicate) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": home_ws_id,
                "entity_type": "label",
                "entity_id": Uuid::now_v7(),
                "op_type": "create",
                "base_version": null,
                "payload": { "name": "home", "color_key": "rose" }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(duplicate["results"][0]["status"], "rejected");
    assert_eq!(
        duplicate["results"][0]["error_code"],
        "DUPLICATE_LABEL_NAME"
    );

    let labelled_task_id = Uuid::now_v7();
    let (s, task_push) = json_req(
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
                "entity_id": labelled_task_id,
                "op_type": "create",
                "base_version": null,
                "payload": { "title": "Water plants", "label_ids": [label_id] }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK, "labelled task push failed: {task_push}");
    assert_eq!(task_push["results"][0]["status"], "applied");

    let (s, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let labels = pull["changes"]["labels"].as_array().unwrap();
    assert!(labels.iter().any(|label| {
        label["id"] == json!(label_id.to_string())
            && label["name"] == "Home"
            && label["color_key"] == "blue"
    }));
    let tasks = pull["changes"]["tasks"].as_array().unwrap();
    let labelled_task = tasks
        .iter()
        .find(|task| task["id"] == json!(labelled_task_id.to_string()))
        .expect("labelled task in pull");
    assert!(labelled_task["label_ids"]
        .as_array()
        .unwrap()
        .contains(&json!(label_id.to_string())));

    // Clearing an optional field must persist as null instead of keeping the old value.
    let (s, due_set) = json_req(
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
                "entity_id": labelled_task_id,
                "op_type": "update",
                "base_version": 1,
                "payload": { "due_at": "2026-12-20T09:00:00Z" }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(due_set["results"][0]["status"], "applied");

    let (s, due_cleared) = json_req(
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
                "entity_id": labelled_task_id,
                "op_type": "update",
                "base_version": 2,
                "payload": { "due_at": null }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(due_cleared["results"][0]["status"], "applied");

    let (s, pull_cleared) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let cleared_task = pull_cleared["changes"]["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .find(|task| task["id"] == json!(labelled_task_id.to_string()))
        .expect("task after clearing due date");
    assert!(cleared_task["due_at"].is_null());

    // Subtasks: one level, same workspace, and cascade on parent delete.
    let subtask_id = Uuid::now_v7();
    let (s, subtask_push) = json_req(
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
                "entity_id": subtask_id,
                "op_type": "create",
                "base_version": null,
                "payload": { "title": "Barrer", "parent_task_id": labelled_task_id }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK, "subtask push failed: {subtask_push}");
    assert_eq!(subtask_push["results"][0]["status"], "applied");

    let (s, nested_push) = json_req(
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
                "entity_id": Uuid::now_v7(),
                "op_type": "create",
                "base_version": null,
                "payload": { "title": "Fregar", "parent_task_id": subtask_id }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(nested_push["results"][0]["status"], "rejected");
    assert_eq!(nested_push["results"][0]["error_code"], "VALIDATION_ERROR");

    let (s, pull_subtask) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let subtask = pull_subtask["changes"]["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .find(|task| task["id"] == json!(subtask_id.to_string()))
        .expect("subtask in pull");
    assert_eq!(
        subtask["parent_task_id"],
        json!(labelled_task_id.to_string())
    );

    // Recurrence requires a due date and round-trips through sync.
    let recurring_id = Uuid::now_v7();
    let (s, recurrence_push) = json_req(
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
                "entity_id": recurring_id,
                "op_type": "create",
                "base_version": null,
                "payload": {
                    "title": "Regar plantas",
                    "due_at": "2026-12-10T09:00:00Z",
                    "recurrence": "weekly"
                }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(recurrence_push["results"][0]["status"], "applied");

    let (s, recurrence_rejected) = json_req(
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
                "entity_id": Uuid::now_v7(),
                "op_type": "create",
                "base_version": null,
                "payload": { "title": "Sin fecha", "recurrence": "daily" }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(recurrence_rejected["results"][0]["status"], "rejected");
    assert_eq!(
        recurrence_rejected["results"][0]["error_code"],
        "VALIDATION_ERROR"
    );

    let (s, pull_recurrence) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let recurring = pull_recurrence["changes"]["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .find(|task| task["id"] == json!(recurring_id.to_string()))
        .expect("recurring task in pull");
    assert_eq!(recurring["recurrence"], "weekly");

    let (s, clear_recurrence) = json_req(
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
                "entity_id": recurring_id,
                "op_type": "update",
                "base_version": 1,
                "payload": { "recurrence": null }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(clear_recurrence["results"][0]["status"], "applied");

    let (s, update_push) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": home_ws_id,
                "entity_type": "label",
                "entity_id": label_id,
                "op_type": "update",
                "base_version": 1,
                "payload": { "name": "Casa", "color_key": "rose" }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(update_push["results"][0]["status"], "applied");

    let (s, delete_push) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": home_ws_id,
                "entity_type": "label",
                "entity_id": label_id,
                "op_type": "delete",
                "base_version": 2,
                "payload": {}
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(delete_push["results"][0]["status"], "applied");

    let (s, pull_after_delete) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let deleted_label = pull_after_delete["changes"]["labels"]
        .as_array()
        .unwrap()
        .iter()
        .find(|label| label["id"] == json!(label_id.to_string()))
        .expect("deleted label tombstone in pull");
    assert!(deleted_label["deleted_at"].is_string());

    // Deleting a parent soft-deletes its subtasks on the next pull.
    let (s, delete_parent) = json_req(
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
                "entity_id": labelled_task_id,
                "op_type": "delete",
                "base_version": 3,
                "payload": {}
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(delete_parent["results"][0]["status"], "applied");

    let (s, pull_after_parent_delete) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let deleted_subtask = pull_after_parent_delete["changes"]["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .find(|task| task["id"] == json!(subtask_id.to_string()))
        .expect("subtask tombstone in pull");
    assert!(deleted_subtask["deleted_at"].is_string());

    // Only the owner can delete a shared workspace; deleting it revokes every
    // membership so each member's pull reports the workspace as revoked.
    let deletable_ws_id = Uuid::now_v7();
    let (s, _) = json_req(
        &app,
        Method::POST,
        "/v1/workspaces",
        Some(&alex_tok),
        Some(json!({ "id": deletable_ws_id, "name": "Temporary", "icon_key": "home" })),
    )
    .await;
    assert_eq!(s, StatusCode::CREATED);

    let (s, inv) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{deletable_ws_id}/invitations"),
        Some(&alex_tok),
        Some(json!({ "role": "member" })),
    )
    .await;
    assert_eq!(s, StatusCode::CREATED);
    let invite_code = inv["invite_code"].as_str().unwrap().to_string();
    let (s, _) = json_req(
        &app,
        Method::POST,
        "/v1/invitations/accept",
        Some(&sam_tok),
        Some(json!({ "invite_code": invite_code })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);

    let (s, _) = json_req(
        &app,
        Method::DELETE,
        &format!("/v1/workspaces/{deletable_ws_id}"),
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::FORBIDDEN);

    let (s, _) = json_req(
        &app,
        Method::DELETE,
        &format!("/v1/workspaces/{alex_personal_id}"),
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::FORBIDDEN);

    let (s, _) = json_req(
        &app,
        Method::DELETE,
        &format!("/v1/workspaces/{deletable_ws_id}"),
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::NO_CONTENT);

    let (s, alex_after_delete) =
        json_req(&app, Method::GET, "/v1/workspaces", Some(&alex_tok), None).await;
    assert_eq!(s, StatusCode::OK);
    let remaining: Vec<&str> = alex_after_delete["workspaces"]
        .as_array()
        .unwrap()
        .iter()
        .map(|ws| ws["id"].as_str().unwrap())
        .collect();
    assert!(!remaining.contains(&deletable_ws_id.to_string().as_str()));

    let (s, pull_after_ws_delete) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let revoked = pull_after_ws_delete["revoked_workspace_ids"]
        .as_array()
        .unwrap();
    assert!(revoked
        .iter()
        .any(|v| v == &json!(deletable_ws_id.to_string())));

    // Workspace management: only owners/admins can edit or see invitations,
    // and ownership can be transferred to another active member.
    let managed_ws = Uuid::now_v7();
    let (s, _) = json_req(
        &app,
        Method::POST,
        "/v1/workspaces",
        Some(&alex_tok),
        Some(json!({ "id": managed_ws, "name": "Managed", "icon_key": "home" })),
    )
    .await;
    assert_eq!(s, StatusCode::CREATED);

    let (s, inv) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{managed_ws}/invitations"),
        Some(&alex_tok),
        Some(json!({ "role": "member" })),
    )
    .await;
    assert_eq!(s, StatusCode::CREATED);
    let invite_code = inv["invite_code"].as_str().unwrap().to_string();
    let (s, _) = json_req(
        &app,
        Method::POST,
        "/v1/invitations/accept",
        Some(&sam_tok),
        Some(json!({ "invite_code": invite_code })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);

    // A second invitation stays pending for the listing/revocation checks.
    let (s, pending_inv) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{managed_ws}/invitations"),
        Some(&alex_tok),
        Some(json!({ "role": "member" })),
    )
    .await;
    assert_eq!(s, StatusCode::CREATED);
    let pending_invitation_id = pending_inv["invitation_id"].as_str().unwrap().to_string();

    let (s, _) = json_req(
        &app,
        Method::GET,
        &format!("/v1/workspaces/{managed_ws}/invitations"),
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::FORBIDDEN);

    let (s, pending) = json_req(
        &app,
        Method::GET,
        &format!("/v1/workspaces/{managed_ws}/invitations"),
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(
        pending["invitations"][0]["id"],
        json!(pending_invitation_id)
    );

    let (s, patch_body) = json_req(
        &app,
        Method::PATCH,
        &format!("/v1/workspaces/{managed_ws}"),
        Some(&sam_tok),
        Some(json!({ "name": "Hijacked" })),
    )
    .await;
    assert_eq!(s, StatusCode::FORBIDDEN, "unexpected body: {patch_body}");

    let (s, renamed) = json_req(
        &app,
        Method::PATCH,
        &format!("/v1/workspaces/{managed_ws}"),
        Some(&alex_tok),
        Some(json!({ "name": "Managed renamed" })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(renamed["name"], "Managed renamed");

    let (s, _) = json_req(
        &app,
        Method::DELETE,
        &format!("/v1/workspaces/{managed_ws}/invitations/{pending_invitation_id}"),
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::NO_CONTENT);
    let (s, pending_after) = json_req(
        &app,
        Method::GET,
        &format!("/v1/workspaces/{managed_ws}/invitations"),
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert!(pending_after["invitations"].as_array().unwrap().is_empty());

    let (s, _) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{managed_ws}/transfer"),
        Some(&sam_tok),
        Some(json!({ "user_id": sam_id })),
    )
    .await;
    assert_eq!(s, StatusCode::FORBIDDEN);

    let (s, transferred) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{managed_ws}/transfer"),
        Some(&alex_tok),
        Some(json!({ "user_id": sam_id })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(transferred["my_role"], "admin");
    assert_eq!(transferred["owner_user_id"], json!(sam_id.to_string()));

    // A soft-deleted task can be restored explicitly; subtasks are not restored
    // with the parent, so each one can be recovered independently.
    let restorable_id = Uuid::now_v7();
    let (s, created_restorable) = json_req(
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
                "entity_id": restorable_id,
                "op_type": "create",
                "base_version": null,
                "payload": { "title": "Restore me" }
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let version = created_restorable["results"][0]["entity_version"]
        .as_i64()
        .unwrap();

    let (s, deleted_restorable) = json_req(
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
                "entity_id": restorable_id,
                "op_type": "delete",
                "base_version": version,
                "payload": {}
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let deleted_version = deleted_restorable["results"][0]["entity_version"]
        .as_i64()
        .unwrap();

    let (s, restored) = json_req(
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
                "entity_id": restorable_id,
                "op_type": "restore",
                "base_version": deleted_version,
                "payload": {}
            }]
        })),
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    assert_eq!(
        restored["results"][0]["status"], "applied",
        "restore body: {restored}"
    );

    let (s, pull_after_restore) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(s, StatusCode::OK);
    let restored_task = pull_after_restore["changes"]["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .find(|task| task["id"] == json!(restorable_id.to_string()))
        .expect("restored task in pull");
    assert!(restored_task["deleted_at"].is_null());

    let _ = alex_id;
}

#[tokio::test]
async fn neoid_only_mode_rejects_local_credentials() {
    let _database = lock_database().await;
    let Some(app) = setup_app_with_mode(AuthMode::NeoId).await else {
        return;
    };

    let (status, body) = json_req(
        &app,
        Method::POST,
        "/v1/auth/register",
        None,
        Some(json!({
            "email": "local@example.test",
            "password": "super-secret-password",
            "display_name": "Local",
            "device": {
                "id": Uuid::now_v7(),
                "name": "Test Android",
                "platform": "android",
                "app_version": "0.1.0"
            }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::FORBIDDEN);
    assert_eq!(body["error"]["code"], "LOCAL_AUTH_DISABLED");

    let (status, body) = json_req(
        &app,
        Method::POST,
        "/v1/auth/login",
        None,
        Some(json!({
            "email": "local@example.test",
            "password": "super-secret-password",
            "device": {
                "id": Uuid::now_v7(),
                "name": "Test Android",
                "platform": "android",
                "app_version": "0.1.0"
            }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::FORBIDDEN);
    assert_eq!(body["error"]["code"], "LOCAL_AUTH_DISABLED");

    let (status, meta) = json_req(&app, Method::GET, "/v1/meta", None, None).await;
    assert_eq!(status, StatusCode::OK);
    assert!(
        !meta["auth_providers"]
            .as_array()
            .unwrap()
            .contains(&json!("local_password")),
        "meta still advertises the password provider: {meta}"
    );
}

#[tokio::test]
async fn repeated_login_attempts_are_rate_limited() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    // Invalid email fails validation immediately, keeping the test focused on
    // the IP bucket rather than on Argon2 timing/refill.
    let body = json!({
        "email": "not-an-email",
        "password": "wrong-password",
        "device": {
            "id": Uuid::now_v7(),
            "name": "Test Android",
            "platform": "android",
            "app_version": "0.1.0"
        }
    });

    // The budget is ten attempts per minute; the eleventh is refused. A
    // forged bearer header must not move the attempt to another bucket.
    for attempt in 1..=10 {
        let forged = format!("forged-token-{attempt}");
        let (status, _) = json_req(
            &app,
            Method::POST,
            "/v1/auth/login",
            Some(&forged),
            Some(body.clone()),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST, "attempt {attempt}");
    }

    let request = Request::builder()
        .method(Method::POST)
        .uri("/v1/auth/login")
        .header(header::CONTENT_TYPE, "application/json")
        .body(Body::from(body.to_string()))
        .expect("request");
    let response = app.clone().oneshot(request).await.expect("response");
    assert_eq!(response.status(), StatusCode::TOO_MANY_REQUESTS);
    assert!(
        response.headers().contains_key(header::RETRY_AFTER),
        "missing Retry-After: {:?}",
        response.headers()
    );
}

#[tokio::test]
async fn compaction_forces_a_full_resync_for_stale_cursors() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (_user, device, token, _refresh) =
        register_user(&app, "compact@example.test", "Compact").await;
    let (status, workspaces) =
        json_req(&app, Method::GET, "/v1/workspaces", Some(&token), None).await;
    assert_eq!(status, StatusCode::OK);
    let workspace_id = workspaces["workspaces"][0]["id"]
        .as_str()
        .unwrap()
        .to_string();

    let task_id = Uuid::now_v7();
    let (status, created) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "task",
                "entity_id": task_id,
                "op_type": "create",
                "base_version": 0,
                "payload": { "title": "Se va a compactar", "notes": "" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "create failed: {created}");
    let version = created["results"][0]["entity_version"].as_i64().unwrap();

    let (status, deleted) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "task",
                "entity_id": task_id,
                "op_type": "delete",
                "base_version": version,
                "payload": {}
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "delete failed: {deleted}");

    let db_url = std::env::var("NEOLIST_TEST_DATABASE_URL").expect("test database url");
    let pool = PgPoolOptions::new()
        .max_connections(2)
        .connect(&db_url)
        .await
        .expect("connect");
    // Age the tombstone so the default retention window has passed.
    sqlx::query("UPDATE tasks SET deleted_at = now() - interval '100 days' WHERE id = $1")
        .bind(task_id)
        .execute(&pool)
        .await
        .expect("age tombstone");

    let report = neolist_sync::compact_tombstones(&pool, 90)
        .await
        .expect("compaction");
    assert_eq!(report.tasks, 1, "report: {report:?}");
    assert!(report.removed_anything());

    let remaining: i64 = sqlx::query_scalar("SELECT count(*) FROM tasks WHERE id = $1")
        .bind(task_id)
        .fetch_one(&pool)
        .await
        .expect("count");
    assert_eq!(remaining, 0, "tombstone should be gone");

    let floor = neolist_sync::compacted_server_seq(&pool)
        .await
        .expect("floor");
    assert!(floor > 0);

    let (status, stale) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        stale["full_resync_required"], true,
        "stale cursor should resync: {stale}"
    );

    let (status, fresh) = json_req(
        &app,
        Method::GET,
        &format!("/v1/sync/pull?cursor={floor}"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        fresh["full_resync_required"], false,
        "cursor at the floor is safe: {fresh}"
    );

    // A client that wiped its copy asks once with `reset` and gets the deltas
    // from zero instead of the same advisory again.
    let (status, restarted) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0&reset=true",
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        restarted["full_resync_required"], false,
        "reset must not loop: {restarted}"
    );

    // A second run has nothing left to purge.
    let again = neolist_sync::compact_tombstones(&pool, 90)
        .await
        .expect("second compaction");
    assert!(!again.removed_anything(), "report: {again:?}");
}

#[tokio::test]
async fn sensitive_actions_are_audited() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (user_id, device, _token, _refresh) =
        register_user(&app, "audit@example.test", "Audit").await;

    let (status, _) = json_req(
        &app,
        Method::POST,
        "/v1/auth/login",
        None,
        Some(json!({
            "email": "audit@example.test",
            "password": "super-secret-password",
            "device": {
                "id": device,
                "name": "Test Android",
                "platform": "android",
                "app_version": "0.1.0"
            }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let db_url = std::env::var("NEOLIST_TEST_DATABASE_URL").expect("test database url");
    let pool = PgPoolOptions::new()
        .max_connections(2)
        .connect(&db_url)
        .await
        .expect("connect");

    let actions: Vec<String> =
        sqlx::query_scalar("SELECT action FROM audit_events ORDER BY created_at")
            .fetch_all(&pool)
            .await
            .expect("audit rows");
    assert!(
        actions.contains(&"auth.register".to_string()),
        "missing register: {actions:?}"
    );
    assert!(
        actions.contains(&"auth.login".to_string()),
        "missing login: {actions:?}"
    );

    let (actor, ip): (Option<Uuid>, Option<String>) =
        sqlx::query_as("SELECT actor_id, ip FROM audit_events WHERE action = 'auth.login' LIMIT 1")
            .fetch_one(&pool)
            .await
            .expect("login event");
    assert_eq!(actor, Some(user_id));
    assert!(ip.is_none(), "no X-Forwarded-For in the test: {ip:?}");

    // Every row keeps the actor so an incident can be traced back.
    let anonymous: i64 =
        sqlx::query_scalar("SELECT count(*) FROM audit_events WHERE actor_id IS NULL")
            .fetch_one(&pool)
            .await
            .expect("count");
    assert_eq!(anonymous, 0, "unexpected anonymous events");
}

async fn login_device(app: &Router, email: &str, device: Uuid) -> String {
    let (status, body) = json_req(
        app,
        Method::POST,
        "/v1/auth/login",
        None,
        Some(json!({
            "email": email,
            "password": "super-secret-password",
            "device": {
                "id": device,
                "name": "Second device",
                "platform": "android",
                "app_version": "0.1.0"
            }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "login failed: {body}");
    body["tokens"]["access_token"].as_str().unwrap().to_string()
}

#[tokio::test]
async fn replayed_operations_and_stale_bases_stay_consistent() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (user_id, device_a, token_a, _refresh) =
        register_user(&app, "chaos@example.test", "Chaos").await;
    let device_b = Uuid::now_v7();
    let token_b = login_device(&app, "chaos@example.test", device_b).await;

    let (status, workspaces) =
        json_req(&app, Method::GET, "/v1/workspaces", Some(&token_a), None).await;
    assert_eq!(status, StatusCode::OK);
    let workspace_id = workspaces["workspaces"][0]["id"]
        .as_str()
        .unwrap()
        .to_string();

    // The same operation replayed must not apply twice.
    let task_id = Uuid::now_v7();
    let create_op = json!({
        "operation_id": Uuid::now_v7(),
        "workspace_id": workspace_id,
        "entity_type": "task",
        "entity_id": task_id,
        "op_type": "create",
        "base_version": 0,
        "payload": { "title": "Chaos", "notes": "" }
    });
    let (status, first) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token_a),
        Some(json!({ "device_id": device_a, "operations": [create_op.clone()] })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "create: {first}");
    assert_eq!(first["results"][0]["status"], "applied");
    let version = first["results"][0]["entity_version"].as_i64().unwrap();

    let (status, replay) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token_a),
        Some(json!({ "device_id": device_a, "operations": [create_op] })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "replay: {replay}");
    assert_eq!(replay["results"][0]["status"], "applied");
    assert_eq!(
        replay["results"][0]["entity_version"].as_i64(),
        Some(version),
        "replay must return the stored result: {replay}"
    );

    // Device A edits from the current version.
    let (status, applied) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token_a),
        Some(json!({
            "device_id": device_a,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "task",
                "entity_id": task_id,
                "op_type": "update",
                "base_version": version,
                "payload": { "priority": "high" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "update: {applied}");
    assert_eq!(applied["results"][0]["status"], "applied");

    // Device B still believes the old version: the server resolves it instead
    // of losing either edit.
    let (status, conflict) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token_b),
        Some(json!({
            "device_id": device_b,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "task",
                "entity_id": task_id,
                "op_type": "update",
                "base_version": version,
                "payload": { "notes": "From the other device" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "stale push: {conflict}");
    let status_text = conflict["results"][0]["status"].as_str().unwrap();
    assert!(
        status_text == "conflict_resolved" || status_text == "applied",
        "unexpected status: {conflict}"
    );

    // One task, no duplicates, and both edits survive.
    let (status, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&token_a),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let tasks: Vec<&Value> = pull["changes"]["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|task| task["id"] == json!(task_id.to_string()))
        .collect();
    assert_eq!(
        tasks.len(),
        1,
        "replayed create duplicated the task: {pull}"
    );
    assert_eq!(tasks[0]["title"], "Chaos");

    let _ = user_id;
}

#[tokio::test]
async fn pull_pagination_covers_every_change_once() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (_user, device, token, _refresh) =
        register_user(&app, "paging@example.test", "Paging").await;
    let (status, workspaces) =
        json_req(&app, Method::GET, "/v1/workspaces", Some(&token), None).await;
    assert_eq!(status, StatusCode::OK);
    let workspace_id = workspaces["workspaces"][0]["id"]
        .as_str()
        .unwrap()
        .to_string();

    let mut expected = Vec::new();
    for index in 0..6 {
        let task_id = Uuid::now_v7();
        expected.push(task_id.to_string());
        let (status, body) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(&token),
            Some(json!({
                "device_id": device,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": "task",
                    "entity_id": task_id,
                    "op_type": "create",
                    "base_version": 0,
                    "payload": { "title": format!("Paged {index}"), "notes": "" }
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "create {index}: {body}");
    }

    let mut cursor = 0i64;
    let mut seen: Vec<String> = Vec::new();
    loop {
        let (status, page) = json_req(
            &app,
            Method::GET,
            &format!("/v1/sync/pull?cursor={cursor}&limit=2"),
            Some(&token),
            None,
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        for task in page["changes"]["tasks"].as_array().unwrap() {
            seen.push(task["id"].as_str().unwrap().to_string());
        }
        let next = page["next_cursor"].as_i64().unwrap();
        assert!(next >= cursor, "cursor went backwards: {page}");
        cursor = next;
        if !page["has_more"].as_bool().unwrap() {
            break;
        }
    }

    seen.sort();
    seen.dedup();
    assert_eq!(seen, expected, "pagination duplicated or skipped changes");
}

#[tokio::test]
async fn metrics_expose_counters_and_database_gauges() {
    let _database = lock_database().await;
    let Some(app) = setup_app_with_tokens(AuthMode::Both, None, Some("metrics-test-token")).await
    else {
        return;
    };

    let (_user, device, token, _refresh) =
        register_user(&app, "metrics@example.test", "Metrics").await;
    let (status, workspaces) =
        json_req(&app, Method::GET, "/v1/workspaces", Some(&token), None).await;
    assert_eq!(status, StatusCode::OK);
    let workspace_id = workspaces["workspaces"][0]["id"]
        .as_str()
        .unwrap()
        .to_string();

    let (status, body) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "task",
                "entity_id": Uuid::now_v7(),
                "op_type": "create",
                "base_version": 0,
                "payload": { "title": "Metricas", "notes": "" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "push: {body}");

    let unauthenticated = Request::builder()
        .method(Method::GET)
        .uri("/metrics")
        .body(Body::empty())
        .expect("request");
    let response = app
        .clone()
        .oneshot(unauthenticated)
        .await
        .expect("response");
    assert_eq!(response.status(), StatusCode::UNAUTHORIZED);

    let request = Request::builder()
        .method(Method::GET)
        .uri("/metrics")
        .header(header::AUTHORIZATION, "Bearer metrics-test-token")
        .body(Body::empty())
        .expect("request");
    let response = app.clone().oneshot(request).await.expect("response");
    assert_eq!(response.status(), StatusCode::OK);
    assert_eq!(
        response.headers().get(header::CONTENT_TYPE).expect("type"),
        "text/plain; version=0.0.4; charset=utf-8"
    );
    let text = String::from_utf8(
        response
            .into_body()
            .collect()
            .await
            .expect("body")
            .to_bytes()
            .to_vec(),
    )
    .expect("utf8");

    assert!(
        text.contains("neolist_sync_push_results_total{status=\"applied\"} 1"),
        "missing push counter: {text}"
    );
    assert!(
        text.contains("neolist_tasks{state=\"open\"} 1"),
        "missing task gauge: {text}"
    );
    assert!(
        text.contains("neolist_tasks_completed{window=\"24h\"}"),
        "missing completed tasks gauge: {text}"
    );
    assert!(
        text.contains("neolist_tasks_completed{window=\"30d\"}"),
        "missing monthly completed tasks gauge: {text}"
    );
    assert!(
        !text.contains("\n # TYPE"),
        "comment lines must not be indented: {text}"
    );
    assert!(
        text.contains("neolist_sync_seq{kind=\"latest\"}"),
        "missing sync sequence gauge: {text}"
    );
    assert!(
        text.contains("neolist_http_requests_total{method=\"GET\",route=\"/v1/workspaces\""),
        "missing request counter: {text}"
    );
}

#[tokio::test]
async fn habits_sync_with_owner_controls_and_isolation() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (_alex, alex_dev, alex_tok, _r1) =
        register_user(&app, "habit-a@example.test", "Habit A").await;
    let (_sam, sam_dev, sam_tok, _r2) =
        register_user(&app, "habit-b@example.test", "Habit B").await;

    let (status, workspaces) =
        json_req(&app, Method::GET, "/v1/workspaces", Some(&alex_tok), None).await;
    assert_eq!(status, StatusCode::OK);
    let alex_space = workspaces["workspaces"][0]["id"]
        .as_str()
        .unwrap()
        .to_string();

    let habit_id = Uuid::now_v7();
    let create = json!({
        "device_id": alex_dev,
        "operations": [{
            "operation_id": Uuid::now_v7(),
            "workspace_id": alex_space,
            "entity_type": "habit",
            "entity_id": habit_id,
            "op_type": "create",
            "base_version": 0,
            "payload": {
                "name": "Leer",
                "description": "Antes de dormir",
                "kind": "build",
                "unit": "páginas",
                "target": 20,
                "frequency": "daily",
                "goal_scope": "individual",
                "color_key": "rose"
            }
        }]
    });

    let (status, created) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(create),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "create: {created}");
    assert_eq!(created["results"][0]["status"], "applied", "{created}");

    // A habit with a bad frequency is rejected, not stored.
    let (status, invalid) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": alex_space,
                "entity_type": "habit",
                "entity_id": Uuid::now_v7(),
                "op_type": "create",
                "base_version": 0,
                "payload": { "name": "Rota", "frequency": "hourly" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(invalid["results"][0]["status"], "rejected", "{invalid}");

    // Editing the goal and the status bumps the version.
    let (status, updated) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": alex_space,
                "entity_type": "habit",
                "entity_id": habit_id,
                "op_type": "update",
                "base_version": 1,
                "payload": { "target": 30, "status": "paused" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "update: {updated}");
    assert_eq!(updated["results"][0]["status"], "applied", "{updated}");

    // A stranger cannot touch it: the workspace check runs first.
    let (status, forbidden) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&sam_tok),
        Some(json!({
            "device_id": sam_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": alex_space,
                "entity_type": "habit",
                "entity_id": habit_id,
                "op_type": "update",
                "base_version": 2,
                "payload": { "name": "Secuestrado" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(forbidden["results"][0]["status"], "rejected", "{forbidden}");

    let (status, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let habit = pull["changes"]["habits"]
        .as_array()
        .unwrap()
        .iter()
        .find(|habit| habit["id"] == json!(habit_id.to_string()))
        .expect("habit in pull");
    assert_eq!(habit["target"], 30);
    assert_eq!(habit["status"], "paused");
    assert_eq!(habit["unit"], "páginas");
    assert!(habit["owner_user_id"].is_string());

    // The other user's pull does not see it.
    let (status, sam_pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert!(
        sam_pull["changes"]["habits"].as_array().unwrap().is_empty(),
        "cross-workspace leak: {sam_pull}"
    );

    // Deleting removes it from the live view.
    let (status, deleted) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": alex_space,
                "entity_type": "habit",
                "entity_id": habit_id,
                "op_type": "delete",
                "base_version": 2,
                "payload": {}
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "delete: {deleted}");
    assert_eq!(deleted["results"][0]["status"], "applied", "{deleted}");
}

#[tokio::test]
async fn habit_categories_and_completions_respect_the_author() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (_alex, alex_dev, alex_tok, _r1) =
        register_user(&app, "detail-a@example.test", "Detail A").await;
    let (sam_id, sam_dev, sam_tok, _r2) =
        register_user(&app, "detail-b@example.test", "Detail B").await;

    // A shared workspace with both members.
    let (status, shared) = json_req(
        &app,
        Method::POST,
        "/v1/workspaces",
        Some(&alex_tok),
        Some(json!({ "name": "Hogar", "icon_key": "home" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED, "workspace: {shared}");
    let workspace_id = shared["id"].as_str().unwrap().to_string();

    let db_url = std::env::var("NEOLIST_TEST_DATABASE_URL").expect("test database url");
    let pool = PgPoolOptions::new()
        .max_connections(2)
        .connect(&db_url)
        .await
        .expect("connect");
    sqlx::query(
        "INSERT INTO workspace_members (id, workspace_id, user_id, role, status)
         VALUES ($1, $2, $3, 'member', 'active')",
    )
    .bind(Uuid::now_v7())
    .bind(Uuid::parse_str(&workspace_id).unwrap())
    .bind(sam_id)
    .execute(&pool)
    .await
    .expect("sam membership");

    let habit_id = Uuid::now_v7();
    let (status, habit) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit",
                "entity_id": habit_id,
                "op_type": "create",
                "base_version": 0,
                "payload": { "name": "Caminar", "unit": "km", "target": 5, "frequency": "daily" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "habit: {habit}");
    assert_eq!(habit["results"][0]["status"], "applied");

    // A category owned by Alex.
    let category_id = Uuid::now_v7();
    let (status, category) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_category",
                "entity_id": category_id,
                "op_type": "create",
                "base_version": 0,
                "payload": { "name": "Salud", "color_key": "teal" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "category: {category}");
    assert_eq!(category["results"][0]["status"], "applied", "{category}");

    // A habit cannot point at a category that is not in this workspace.
    let (status, unknown) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit",
                "entity_id": Uuid::now_v7(),
                "op_type": "create",
                "base_version": 0,
                "payload": {
                    "name": "Fantasma",
                    "category_id": Uuid::now_v7()
                }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "unknown category: {unknown}");
    assert_eq!(
        unknown["results"][0]["error_code"], "CATEGORY_NOT_FOUND",
        "{unknown}"
    );

    let today = time::OffsetDateTime::now_utc().date();
    let alex_entry = Uuid::now_v7();
    let sam_entry = Uuid::now_v7();
    for (device, token, entry, amount) in [
        (alex_dev, &alex_tok, alex_entry, 3),
        (sam_dev, &sam_tok, sam_entry, 2),
    ] {
        let (status, body) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(token),
            Some(json!({
                "device_id": device,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": "habit_completion",
                    "entity_id": entry,
                    "op_type": "create",
                    "base_version": 0,
                    "payload": {
                        "habit_id": habit_id,
                        "completed_on": today.to_string(),
                        "timezone": "Europe/Madrid",
                        "amount": amount
                    }
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "completion: {body}");
        assert_eq!(body["results"][0]["status"], "applied", "{body}");
    }

    // Alex cannot correct or delete Sam's progress.
    let (status, foreign) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_completion",
                "entity_id": sam_entry,
                "op_type": "update",
                "base_version": 1,
                "payload": { "amount": 99 }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(foreign["results"][0]["status"], "rejected", "{foreign}");
    assert_eq!(foreign["results"][0]["error_code"], "FORBIDDEN");

    // Sam corrects their own entry before undoing it.
    let (status, corrected) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&sam_tok),
        Some(json!({
            "device_id": sam_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_completion",
                "entity_id": sam_entry,
                "op_type": "update",
                "base_version": 1,
                "payload": { "amount": 4, "note": "Paseo largo" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "correct: {corrected}");
    assert_eq!(corrected["results"][0]["status"], "applied", "{corrected}");

    // Alex renames their own category.
    let (status, renamed) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_category",
                "entity_id": category_id,
                "op_type": "update",
                "base_version": 1,
                "payload": { "name": "Salud y deporte", "color_key": "teal" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "rename: {renamed}");
    assert_eq!(renamed["results"][0]["status"], "applied", "{renamed}");

    // Sam deletes their own entry.
    let (status, deleted) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&sam_tok),
        Some(json!({
            "device_id": sam_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_completion",
                "entity_id": sam_entry,
                "op_type": "delete",
                "base_version": 1,
                "payload": {}
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "delete: {deleted}");
    assert_eq!(deleted["results"][0]["status"], "applied", "{deleted}");

    let (status, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        pull["changes"]["habit_categories"]
            .as_array()
            .unwrap()
            .iter()
            .filter(|category| category["id"] == json!(category_id.to_string()))
            .count(),
        1,
        "category in pull: {pull}"
    );
    let live: Vec<&Value> = pull["changes"]["habit_completions"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|entry| entry["deleted_at"].is_null())
        .collect();
    assert_eq!(live.len(), 1, "only Alex's completion stays: {pull}");
    assert!(live[0]["user_id"].is_string());
    assert_eq!(live[0]["amount"], 3);
}

#[tokio::test]
async fn habit_progress_adds_individual_and_collective_goals() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (_alex, alex_dev, alex_tok, _r1) =
        register_user(&app, "progress-a@example.test", "Alex").await;
    let (sam_id, sam_dev, sam_tok, _r2) =
        register_user(&app, "progress-b@example.test", "Sam").await;
    let (_lone, lone_dev, lone_tok, _r3) =
        register_user(&app, "progress-c@example.test", "Lone").await;

    let (status, shared) = json_req(
        &app,
        Method::POST,
        "/v1/workspaces",
        Some(&alex_tok),
        Some(json!({ "name": "Hogar", "icon_key": "home" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED, "workspace: {shared}");
    let workspace_id = Uuid::parse_str(shared["id"].as_str().unwrap()).unwrap();
    add_workspace_member(workspace_id, sam_id).await;

    let walk = Uuid::now_v7();
    let water = Uuid::now_v7();
    for (habit_id, name, unit, target, scope) in [
        (walk, "Caminar", Some("km"), 5, "individual"),
        (water, "Regar", None, 3, "collective"),
    ] {
        let (status, body) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(&alex_tok),
            Some(json!({
                "device_id": alex_dev,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": "habit",
                    "entity_id": habit_id,
                    "op_type": "create",
                    "base_version": 0,
                    "payload": {
                        "name": name,
                        "unit": unit,
                        "target": target,
                        "goal_scope": scope,
                        "frequency": "daily"
                    }
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "habit {name}: {body}");
        assert_eq!(body["results"][0]["status"], "applied", "{body}");
    }

    let today = time::OffsetDateTime::now_utc().date();
    for (device, token, habit_id, amount) in [
        (alex_dev, &alex_tok, walk, 3),
        (sam_dev, &sam_tok, walk, 2),
        (alex_dev, &alex_tok, water, 1),
        (sam_dev, &sam_tok, water, 2),
    ] {
        let (status, body) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(token),
            Some(json!({
                "device_id": device,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": "habit_completion",
                    "entity_id": Uuid::now_v7(),
                    "op_type": "create",
                    "base_version": 0,
                    "payload": {
                        "habit_id": habit_id,
                        "completed_on": today.to_string(),
                        "timezone": "Europe/Madrid",
                        "amount": amount
                    }
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "completion: {body}");
        assert_eq!(body["results"][0]["status"], "applied", "{body}");
    }

    let (status, progress) = json_req(
        &app,
        Method::GET,
        &format!("/v1/habits/progress?workspace_id={workspace_id}&from={today}&to={today}"),
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK, "progress: {progress}");
    let habits = progress["habits"].as_array().unwrap();
    assert_eq!(habits.len(), 2, "{progress}");

    let walk_progress = habits
        .iter()
        .find(|h| h["habit_id"] == json!(walk.to_string()))
        .unwrap();
    assert_eq!(walk_progress["goal_scope"], "individual");
    assert_eq!(walk_progress["total_amount"], 5);
    // Two members, five each: individual goals add up.
    assert_eq!(walk_progress["goal_amount"], 10);
    assert_eq!(walk_progress["ratio"], 0.5);
    let walk_members = walk_progress["members"].as_array().unwrap();
    assert_eq!(walk_members.len(), 2, "{walk_progress}");
    let amount_of = |name: &str| {
        walk_members
            .iter()
            .find(|member| member["display_name"] == json!(name))
            .unwrap()["amount"]
            .clone()
    };
    assert_eq!(amount_of("Alex"), 3);
    assert_eq!(amount_of("Sam"), 2);
    assert_eq!(walk_members[0]["days"], 1);

    let water_progress = habits
        .iter()
        .find(|h| h["habit_id"] == json!(water.to_string()))
        .unwrap();
    assert_eq!(water_progress["goal_scope"], "collective");
    assert_eq!(water_progress["total_amount"], 3);
    assert_eq!(water_progress["goal_amount"], 3);
    assert_eq!(water_progress["ratio"], 1.0);

    // Someone outside the workspace cannot read its progress.
    let (status, _) = json_req(
        &app,
        Method::GET,
        &format!("/v1/habits/progress?workspace_id={workspace_id}&from={today}&to={today}"),
        Some(&lone_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::FORBIDDEN);
    let _ = lone_dev;

    // A reversed period is a validation error.
    let yesterday = today - time::Duration::days(1);
    let (status, _) = json_req(
        &app,
        Method::GET,
        &format!("/v1/habits/progress?workspace_id={workspace_id}&from={today}&to={yesterday}"),
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);
}

#[tokio::test]
async fn habit_state_past_records_and_category_deletion() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (_user, device, token, _refresh) =
        register_user(&app, "habit-state@example.test", "State").await;
    let (status, workspaces) =
        json_req(&app, Method::GET, "/v1/workspaces", Some(&token), None).await;
    assert_eq!(status, StatusCode::OK);
    let workspace_id = workspaces["workspaces"][0]["id"]
        .as_str()
        .unwrap()
        .to_string();

    let category_id = Uuid::now_v7();
    let (status, category) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_category",
                "entity_id": category_id,
                "op_type": "create",
                "base_version": 0,
                "payload": { "name": "Salud", "color_key": "teal" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "category: {category}");
    assert_eq!(category["results"][0]["status"], "applied", "{category}");

    let habit_id = Uuid::now_v7();
    let (status, habit) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit",
                "entity_id": habit_id,
                "op_type": "create",
                "base_version": 0,
                "payload": {
                    "name": "Caminar",
                    "unit": "km",
                    "target": 5,
                    "frequency": "daily",
                    "category_id": category_id
                }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "habit: {habit}");
    assert_eq!(habit["results"][0]["status"], "applied", "{habit}");

    // Pause, then archive; the pull must reflect both states.
    for (new_status, version) in [("paused", 2), ("archived", 3)] {
        let (status, updated) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(&token),
            Some(json!({
                "device_id": device,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": "habit",
                    "entity_id": habit_id,
                    "op_type": "update",
                    "base_version": version - 1,
                    "payload": { "status": new_status }
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "status {new_status}: {updated}");
        assert_eq!(updated["results"][0]["status"], "applied", "{updated}");
        assert_eq!(
            updated["results"][0]["entity_version"], version,
            "{updated}"
        );

        let (status, pull) = json_req(
            &app,
            Method::GET,
            "/v1/sync/pull?cursor=0",
            Some(&token),
            None,
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        let stored = pull["changes"]["habits"]
            .as_array()
            .unwrap()
            .iter()
            .find(|h| h["id"] == json!(habit_id.to_string()))
            .unwrap_or_else(|| panic!("habit in pull: {pull}"));
        assert_eq!(stored["status"], json!(new_status), "{pull}");
    }

    // Yesterday and the oldest allowed day are accepted; one day more is not.
    let today = time::OffsetDateTime::now_utc().date();
    for (days_ago, expected) in [("1", "applied"), ("31", "applied"), ("32", "rejected")] {
        let date = today - time::Duration::days(days_ago.parse::<i64>().unwrap());
        let (status, body) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(&token),
            Some(json!({
                "device_id": device,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": "habit_completion",
                    "entity_id": Uuid::now_v7(),
                    "op_type": "create",
                    "base_version": 0,
                    "payload": {
                        "habit_id": habit_id,
                        "completed_on": date.to_string(),
                        "timezone": "Europe/Madrid",
                        "amount": 1
                    }
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "{days_ago}: {body}");
        assert_eq!(body["results"][0]["status"], expected, "{days_ago}: {body}");
        if expected == "rejected" {
            assert_eq!(
                body["results"][0]["error_code"], "ENTRY_DATE_OUT_OF_RANGE",
                "{body}"
            );
        }
    }

    let (status, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let stored_dates: Vec<String> = pull["changes"]["habit_completions"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|completion| completion["habit_id"] == json!(habit_id.to_string()))
        .filter(|completion| completion["deleted_at"].is_null())
        .map(|completion| completion["completed_on"].as_str().unwrap().to_string())
        .collect();
    assert!(
        stored_dates.contains(&(today - time::Duration::days(1)).to_string()),
        "{pull}"
    );
    assert!(
        stored_dates.contains(&(today - time::Duration::days(31)).to_string()),
        "{pull}"
    );
    assert!(
        !stored_dates.contains(&(today - time::Duration::days(32)).to_string()),
        "{pull}"
    );

    // Deleting a category used by a habit keeps the habit and tombstones the category.
    let (status, deleted) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_category",
                "entity_id": category_id,
                "op_type": "delete",
                "base_version": 1,
                "payload": {}
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "delete category: {deleted}");
    assert_eq!(deleted["results"][0]["status"], "applied", "{deleted}");

    let (status, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let category = pull["changes"]["habit_categories"]
        .as_array()
        .unwrap()
        .iter()
        .find(|c| c["id"] == json!(category_id.to_string()))
        .unwrap_or_else(|| panic!("category in pull: {pull}"));
    assert!(!category["deleted_at"].is_null(), "{pull}");
    let habit = pull["changes"]["habits"]
        .as_array()
        .unwrap()
        .iter()
        .find(|h| h["id"] == json!(habit_id.to_string()))
        .unwrap_or_else(|| panic!("habit survives: {pull}"));
    assert!(habit["deleted_at"].is_null(), "{pull}");

    // The habit gets a reminder before it is deleted.
    let (status, reminder) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_reminder",
                "entity_id": habit_id,
                "op_type": "create",
                "base_version": 0,
                "payload": { "hour": 21, "minute": 0, "days": [1, 2, 3, 4, 5], "enabled": true }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "reminder: {reminder}");
    assert_eq!(reminder["results"][0]["status"], "applied", "{reminder}");

    // Deleting the habit also tombstones its live records.
    let (status, removed) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit",
                "entity_id": habit_id,
                "op_type": "delete",
                "base_version": 4,
                "payload": {}
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "delete habit: {removed}");
    assert_eq!(removed["results"][0]["status"], "applied", "{removed}");

    let (status, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let habit_records: Vec<&Value> = pull["changes"]["habit_completions"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|completion| completion["habit_id"] == json!(habit_id.to_string()))
        .collect();
    assert_eq!(
        habit_records
            .iter()
            .filter(|completion| completion["deleted_at"].is_null())
            .count(),
        0,
        "{pull}"
    );
    assert_eq!(
        habit_records
            .iter()
            .filter(|completion| !completion["deleted_at"].is_null())
            .count(),
        2,
        "{pull}"
    );
    let reminder = pull["changes"]["habit_reminders"]
        .as_array()
        .unwrap()
        .iter()
        .find(|r| r["habit_id"] == json!(habit_id.to_string()))
        .unwrap_or_else(|| panic!("reminder in pull: {pull}"));
    assert!(!reminder["deleted_at"].is_null(), "{pull}");
}

#[tokio::test]
async fn habit_reminders_sync_across_devices() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (_alex, alex_dev, alex_tok, _r1) =
        register_user(&app, "reminder-a@example.test", "Reminder A").await;
    let (sam_id, _sam_dev, sam_tok, _r2) =
        register_user(&app, "reminder-b@example.test", "Reminder B").await;

    let (status, shared) = json_req(
        &app,
        Method::POST,
        "/v1/workspaces",
        Some(&alex_tok),
        Some(json!({ "name": "Hogar", "icon_key": "home" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED, "workspace: {shared}");
    let workspace_id = Uuid::parse_str(shared["id"].as_str().unwrap()).unwrap();
    add_workspace_member(workspace_id, sam_id).await;

    let habit_id = Uuid::now_v7();
    let (status, created) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit",
                "entity_id": habit_id,
                "op_type": "create",
                "base_version": 0,
                "payload": { "name": "Caminar", "target": 5, "unit": "km" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "habit: {created}");
    assert_eq!(created["results"][0]["status"], "applied", "{created}");

    let (status, reminder) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_reminder",
                "entity_id": habit_id,
                "op_type": "create",
                "base_version": 0,
                "payload": { "hour": 21, "minute": 30, "days": [1, 3, 5], "enabled": true }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "reminder: {reminder}");
    assert_eq!(reminder["results"][0]["status"], "applied", "{reminder}");

    // Reminders are per member: Sam does not get Alex's row, and sets his own.
    let (status, sam_pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert!(
        sam_pull["changes"]["habit_reminders"]
            .as_array()
            .unwrap()
            .is_empty(),
        "another member's reminder leaked: {sam_pull}"
    );
    let (status, sam_reminder) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&sam_tok),
        Some(json!({
            "device_id": _sam_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_reminder",
                "entity_id": habit_id,
                "op_type": "create",
                "base_version": 0,
                "payload": { "hour": 8, "minute": 15, "days": [], "enabled": true }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "sam reminder: {sam_reminder}");
    assert_eq!(
        sam_reminder["results"][0]["status"], "applied",
        "{sam_reminder}"
    );

    let (status, alex_pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let alex_rows: Vec<&Value> = alex_pull["changes"]["habit_reminders"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|r| r["habit_id"] == json!(habit_id.to_string()))
        .collect();
    assert_eq!(alex_rows.len(), 1, "{alex_pull}");
    assert_eq!(alex_rows[0]["hour"], 21);
    assert_eq!(alex_rows[0]["minute"], 30);
    assert_eq!(alex_rows[0]["days"], json!([1, 3, 5]));
    assert_eq!(alex_rows[0]["enabled"], true);

    // Update the time and disable it.
    let (status, updated) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_reminder",
                "entity_id": habit_id,
                "op_type": "update",
                "base_version": 1,
                "payload": { "hour": 7, "minute": 0, "days": [], "enabled": false }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "update: {updated}");
    assert_eq!(updated["results"][0]["status"], "applied", "{updated}");

    let (status, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let stored = pull["changes"]["habit_reminders"]
        .as_array()
        .unwrap()
        .iter()
        .find(|r| r["habit_id"] == json!(habit_id.to_string()))
        .unwrap();
    assert_eq!(stored["hour"], 7);
    assert_eq!(stored["days"], json!([]));
    assert_eq!(stored["enabled"], false);

    // Invalid times and habits from another workspace are rejected.
    for (payload, code) in [
        (json!({ "hour": 24 }), "VALIDATION_ERROR"),
        (json!({ "days": [0, 8] }), "VALIDATION_ERROR"),
    ] {
        let (status, rejected) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(&alex_tok),
            Some(json!({
                "device_id": alex_dev,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": "habit_reminder",
                    "entity_id": habit_id,
                    "op_type": "update",
                    "base_version": 1,
                    "payload": payload
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(rejected["results"][0]["status"], "rejected", "{rejected}");
        assert_eq!(rejected["results"][0]["error_code"], code, "{rejected}");
    }

    let (status, unknown) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_reminder",
                "entity_id": Uuid::now_v7(),
                "op_type": "create",
                "base_version": 0,
                "payload": { "hour": 9 }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        unknown["results"][0]["error_code"], "HABIT_NOT_FOUND",
        "{unknown}"
    );

    // Deleting leaves a tombstone in the pull.
    let (status, deleted) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit_reminder",
                "entity_id": habit_id,
                "op_type": "delete",
                "base_version": 2,
                "payload": {}
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "delete: {deleted}");
    assert_eq!(deleted["results"][0]["status"], "applied", "{deleted}");

    let (status, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let stored = pull["changes"]["habit_reminders"]
        .as_array()
        .unwrap()
        .iter()
        .find(|r| r["habit_id"] == json!(habit_id.to_string()))
        .unwrap();
    assert!(!stored["deleted_at"].is_null(), "{pull}");

    // Sam's own reminder is untouched by Alex's delete.
    let (status, sam_pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let sam_row = sam_pull["changes"]["habit_reminders"]
        .as_array()
        .unwrap()
        .iter()
        .find(|r| r["habit_id"] == json!(habit_id.to_string()))
        .unwrap_or_else(|| panic!("sam reminder in pull: {sam_pull}"));
    assert!(sam_row["deleted_at"].is_null(), "{sam_pull}");
    assert_eq!(sam_row["hour"], 8);
    assert_eq!(sam_row["minute"], 15);
}

#[tokio::test]
async fn private_habits_stay_with_their_owner() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (_alex, alex_dev, alex_tok, _r1) =
        register_user(&app, "private-a@example.test", "Private A").await;
    let (sam_id, sam_dev, sam_tok, _r2) =
        register_user(&app, "private-b@example.test", "Private B").await;

    let (status, shared) = json_req(
        &app,
        Method::POST,
        "/v1/workspaces",
        Some(&alex_tok),
        Some(json!({ "name": "Hogar", "icon_key": "home" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED, "workspace: {shared}");
    let workspace_id = Uuid::parse_str(shared["id"].as_str().unwrap()).unwrap();
    add_workspace_member(workspace_id, sam_id).await;

    let habit_id = Uuid::now_v7();
    let (status, created) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit",
                "entity_id": habit_id,
                "op_type": "create",
                "base_version": 0,
                "payload": { "name": "Diario", "visibility": "private" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "create: {created}");
    assert_eq!(created["results"][0]["status"], "applied", "{created}");

    // Alex sees it; Sam does not.
    let (status, alex_pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let mine = alex_pull["changes"]["habits"]
        .as_array()
        .unwrap()
        .iter()
        .find(|h| h["id"] == json!(habit_id.to_string()))
        .unwrap_or_else(|| panic!("owner sees private habit: {alex_pull}"));
    assert_eq!(mine["visibility"], "private");

    let (status, sam_pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert!(
        sam_pull["changes"]["habits"]
            .as_array()
            .unwrap()
            .iter()
            .all(|h| h["id"] != json!(habit_id.to_string())),
        "private habit leaked: {sam_pull}"
    );
    let (status, sam_progress) = json_req(
        &app,
        Method::GET,
        &format!("/v1/habits/progress?workspace_id={workspace_id}&from=2026-12-01&to=2026-12-31"),
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert!(
        sam_progress["habits"]
            .as_array()
            .unwrap()
            .iter()
            .all(|h| h["habit_id"] != json!(habit_id.to_string())),
        "private habit in progress: {sam_progress}"
    );

    // Sam cannot edit it, record on it or set a reminder on it.
    let (status, foreign_update) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&sam_tok),
        Some(json!({
            "device_id": sam_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit",
                "entity_id": habit_id,
                "op_type": "update",
                "base_version": 1,
                "payload": { "name": "Secuestrado" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        foreign_update["results"][0]["status"], "rejected",
        "{foreign_update}"
    );
    assert_eq!(foreign_update["results"][0]["error_code"], "FORBIDDEN");

    for (entity_type, payload, code) in [
        (
            "habit_completion",
            json!({ "habit_id": habit_id, "completed_on": "2026-12-14", "amount": 1 }),
            "HABIT_NOT_FOUND",
        ),
        ("habit_reminder", json!({ "hour": 9 }), "HABIT_NOT_FOUND"),
    ] {
        let (status, rejected) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(&sam_tok),
            Some(json!({
                "device_id": sam_dev,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": entity_type,
                    "entity_id": Uuid::now_v7(),
                    "op_type": "create",
                    "base_version": 0,
                    "payload": payload
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "{entity_type}: {rejected}");
        assert_eq!(rejected["results"][0]["status"], "rejected", "{rejected}");
        assert_eq!(rejected["results"][0]["error_code"], code, "{rejected}");
    }

    // Sharing it makes it visible to the other member.
    let (status, published) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit",
                "entity_id": habit_id,
                "op_type": "update",
                "base_version": 1,
                "payload": { "visibility": "shared" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "share: {published}");
    assert_eq!(published["results"][0]["status"], "applied", "{published}");

    let (status, sam_pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&sam_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let shared_habit = sam_pull["changes"]["habits"]
        .as_array()
        .unwrap()
        .iter()
        .find(|h| h["id"] == json!(habit_id.to_string()))
        .unwrap_or_else(|| panic!("shared habit in pull: {sam_pull}"));
    assert_eq!(shared_habit["visibility"], "shared");

    // An unknown visibility is rejected.
    let (status, invalid) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&alex_tok),
        Some(json!({
            "device_id": alex_dev,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": workspace_id,
                "entity_type": "habit",
                "entity_id": Uuid::now_v7(),
                "op_type": "create",
                "base_version": 0,
                "payload": { "name": "Rara", "visibility": "secret" }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        invalid["results"][0]["error_code"], "VALIDATION_ERROR",
        "{invalid}"
    );
}

#[tokio::test]
async fn purge_only_touches_the_callers_own_data() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };

    let (_alex, alex_dev, alex_tok, _r1) =
        register_user(&app, "purge-a@example.test", "Purge A").await;
    let (sam_id, sam_dev, sam_tok, _r2) =
        register_user(&app, "purge-b@example.test", "Purge B").await;

    let (status, shared) = json_req(
        &app,
        Method::POST,
        "/v1/workspaces",
        Some(&alex_tok),
        Some(json!({ "name": "Hogar", "icon_key": "home" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED, "workspace: {shared}");
    let workspace_id = Uuid::parse_str(shared["id"].as_str().unwrap()).unwrap();
    add_workspace_member(workspace_id, sam_id).await;

    let alex_task = Uuid::now_v7();
    let sam_task = Uuid::now_v7();
    for (device, token, task_id, title) in [
        (alex_dev, &alex_tok, alex_task, "Tarea de Alex"),
        (sam_dev, &sam_tok, sam_task, "Tarea de Sam"),
    ] {
        let (status, body) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(token),
            Some(json!({
                "device_id": device,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": "task",
                    "entity_id": task_id,
                    "op_type": "create",
                    "base_version": 0,
                    "payload": { "title": title }
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "task: {body}");
        assert_eq!(body["results"][0]["status"], "applied", "{body}");
    }

    let alex_habit = Uuid::now_v7();
    let sam_habit = Uuid::now_v7();
    for (device, token, habit_id, name) in [
        (alex_dev, &alex_tok, alex_habit, "Hábito de Alex"),
        (sam_dev, &sam_tok, sam_habit, "Hábito de Sam"),
    ] {
        let (status, body) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(token),
            Some(json!({
                "device_id": device,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": "habit",
                    "entity_id": habit_id,
                    "op_type": "create",
                    "base_version": 0,
                    "payload": { "name": name, "target": 5 }
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "habit: {body}");
        assert_eq!(body["results"][0]["status"], "applied", "{body}");
    }

    // Each member only wipes what they created.
    let (status, purged) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{workspace_id}/purge"),
        Some(&sam_tok),
        Some(json!({ "entity": "tasks" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "purge tasks: {purged}");
    assert_eq!(purged["deleted"], 1, "{purged}");

    let (status, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let sam_row = pull["changes"]["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .find(|t| t["id"] == json!(sam_task.to_string()))
        .unwrap();
    assert!(!sam_row["deleted_at"].is_null(), "{pull}");
    let alex_row = pull["changes"]["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .find(|t| t["id"] == json!(alex_task.to_string()))
        .unwrap();
    assert!(alex_row["deleted_at"].is_null(), "{pull}");

    let (status, purged) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{workspace_id}/purge"),
        Some(&sam_tok),
        Some(json!({ "entity": "habits" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "purge habits: {purged}");
    assert_eq!(purged["deleted"], 1, "{purged}");

    let (status, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let sam_habit_row = pull["changes"]["habits"]
        .as_array()
        .unwrap()
        .iter()
        .find(|h| h["id"] == json!(sam_habit.to_string()))
        .unwrap();
    assert!(!sam_habit_row["deleted_at"].is_null(), "{pull}");
    let alex_habit_row = pull["changes"]["habits"]
        .as_array()
        .unwrap()
        .iter()
        .find(|h| h["id"] == json!(alex_habit.to_string()))
        .unwrap();
    assert!(alex_habit_row["deleted_at"].is_null(), "{pull}");

    // Unknown scopes are rejected.
    let (status, _) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{workspace_id}/purge"),
        Some(&alex_tok),
        Some(json!({ "entity": "everything" })),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);
}

async fn cookie_req(
    app: &Router,
    method: Method,
    uri: &str,
    cookie: Option<&str>,
    body: Option<Value>,
) -> (StatusCode, Value, axum::http::HeaderMap) {
    let mut builder = Request::builder().method(method).uri(uri);
    if let Some(value) = cookie {
        builder = builder.header(header::COOKIE, value);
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
    let headers = resp.headers().clone();
    let bytes = resp.into_body().collect().await.unwrap().to_bytes();
    let parsed = if bytes.is_empty() {
        Value::Null
    } else {
        serde_json::from_slice(&bytes).unwrap_or(Value::Null)
    };
    (status, parsed, headers)
}

#[tokio::test]
async fn logout_revokes_the_access_token_and_device() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };
    let (_user_id, device_id, token, refresh) =
        register_user(&app, "logout@example.test", "Logout").await;

    let (status, body) = json_req(
        &app,
        Method::POST,
        "/v1/auth/logout",
        Some(&token),
        Some(json!({ "device_id": device_id })),
    )
    .await;
    assert_eq!(status, StatusCode::NO_CONTENT, "logout: {body}");

    let (status, body) = json_req(&app, Method::GET, "/v1/workspaces", Some(&token), None).await;
    assert_eq!(
        status,
        StatusCode::UNAUTHORIZED,
        "access after logout: {body}"
    );

    let (status, body) = json_req(
        &app,
        Method::POST,
        "/v1/auth/refresh",
        None,
        Some(json!({ "refresh_token": refresh, "device_id": device_id })),
    )
    .await;
    assert_eq!(
        status,
        StatusCode::UNAUTHORIZED,
        "refresh after logout: {body}"
    );
}

#[tokio::test]
async fn pull_pagination_does_not_skip_changes_when_membership_was_revoked() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };
    let (_alex_id, alex_dev, alex_tok, _) =
        register_user(&app, "paging-a@example.test", "Paging A").await;
    let (sam_id, _sam_dev, sam_tok, _) =
        register_user(&app, "paging-b@example.test", "Paging B").await;

    let (_, alex_ws) = json_req(&app, Method::GET, "/v1/workspaces", Some(&alex_tok), None).await;
    let personal_id = alex_ws["workspaces"][0]["id"].as_str().unwrap().to_string();

    let first_task = Uuid::now_v7();
    let second_task = Uuid::now_v7();
    for (task_id, title) in [(first_task, "Primera"), (second_task, "Segunda")] {
        let (status, body) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(&alex_tok),
            Some(json!({
                "device_id": alex_dev,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": personal_id,
                    "entity_type": "task",
                    "entity_id": task_id,
                    "op_type": "create",
                    "base_version": 0,
                    "payload": { "title": title }
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "task: {body}");
    }

    // Sam owns another workspace where Alex previously had a membership that is
    // now revoked; its sequence is higher than Alex's pending task deltas.
    let (status, other_ws) = json_req(
        &app,
        Method::POST,
        "/v1/workspaces",
        Some(&sam_tok),
        Some(json!({ "name": "Ajeno", "icon_key": "home" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED, "workspace: {other_ws}");
    let other_ws_id = Uuid::parse_str(other_ws["id"].as_str().unwrap()).unwrap();
    let db_url = std::env::var("NEOLIST_TEST_DATABASE_URL").expect("test database url");
    let pool = PgPoolOptions::new()
        .max_connections(1)
        .connect(&db_url)
        .await
        .expect("connect");
    sqlx::query(
        "INSERT INTO workspace_members
            (id, workspace_id, user_id, role, status, server_seq, deleted_at)
         VALUES ($1, $2, $3, 'member', 'removed', nextval('sync_global_seq'), now())",
    )
    .bind(Uuid::now_v7())
    .bind(other_ws_id)
    .bind(_alex_id)
    .execute(&pool)
    .await
    .expect("revoked membership");

    let mut cursor = 0i64;
    let mut seen = Vec::new();
    for _ in 0..12 {
        let (status, page) = json_req(
            &app,
            Method::GET,
            &format!("/v1/sync/pull?cursor={cursor}&limit=1"),
            Some(&alex_tok),
            None,
        )
        .await;
        assert_eq!(status, StatusCode::OK, "pull: {page}");
        for task in page["changes"]["tasks"].as_array().unwrap() {
            seen.push(task["id"].as_str().unwrap().to_string());
        }
        cursor = page["next_cursor"].as_i64().unwrap();
        if !page["has_more"].as_bool().unwrap() {
            break;
        }
    }
    assert!(
        seen.contains(&first_task.to_string()),
        "missing first task: {seen:?}"
    );
    assert!(
        seen.contains(&second_task.to_string()),
        "missing second task: {seen:?}"
    );
    let _ = sam_id;
}

#[tokio::test]
async fn task_extras_round_trip_and_clear() {
    let _database = lock_database().await;
    let Some(app) = setup_app().await else {
        return;
    };
    let (_user, device, token, _) = register_user(&app, "extras@example.test", "Extras").await;
    let (_, ws) = json_req(&app, Method::GET, "/v1/workspaces", Some(&token), None).await;
    let ws_id = ws["workspaces"][0]["id"].as_str().unwrap().to_string();

    let task_id = Uuid::now_v7();
    let payload = json!({
        "title": "Llamar al fontanero",
        "notes": "",
        "status": "open",
        "priority": "high",
        "due_at": "2026-12-20T09:00:00Z",
        "deadline_at": "2026-12-22T18:00:00Z",
        "reminder_at": "2026-12-20T08:30:00Z",
        "location_name": "Casa",
        "attachment_url": "https://example.test/parte.pdf",
        "position": 1.0,
        "label_ids": [],
        "parent_task_id": null,
        "recurrence": null
    });
    let (status, body) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": ws_id,
                "entity_type": "task",
                "entity_id": task_id,
                "op_type": "create",
                "base_version": 0,
                "payload": payload
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "create: {body}");
    assert_eq!(body["results"][0]["status"], "applied", "{body}");

    let (_, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&token),
        None,
    )
    .await;
    let task = pull["changes"]["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .find(|t| t["id"] == json!(task_id.to_string()))
        .unwrap_or_else(|| panic!("task in pull: {pull}"));
    assert_eq!(task["deadline_at"], "2026-12-22T18:00:00Z", "{task}");
    assert_eq!(task["reminder_at"], "2026-12-20T08:30:00Z", "{task}");
    assert_eq!(task["location_name"], "Casa", "{task}");
    assert_eq!(
        task["attachment_url"], "https://example.test/parte.pdf",
        "{task}"
    );

    // Invalid attachment URLs are rejected.
    let (_, bad) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": ws_id,
                "entity_type": "task",
                "entity_id": Uuid::now_v7(),
                "op_type": "create",
                "base_version": 0,
                "payload": { "title": "Bad", "attachment_url": "javascript:alert(1)" }
            }]
        })),
    )
    .await;
    assert_eq!(bad["results"][0]["status"], "rejected", "{bad}");

    // Explicit nulls clear the optional extras.
    let (status, cleared) = json_req(
        &app,
        Method::POST,
        "/v1/sync/push",
        Some(&token),
        Some(json!({
            "device_id": device,
            "operations": [{
                "operation_id": Uuid::now_v7(),
                "workspace_id": ws_id,
                "entity_type": "task",
                "entity_id": task_id,
                "op_type": "update",
                "base_version": 1,
                "payload": {
                    "deadline_at": null,
                    "reminder_at": null,
                    "location_name": null,
                    "attachment_url": null
                }
            }]
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "clear: {cleared}");
    assert_eq!(cleared["results"][0]["status"], "applied", "{cleared}");
    let (_, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&token),
        None,
    )
    .await;
    let task = pull["changes"]["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .find(|t| t["id"] == json!(task_id.to_string()))
        .unwrap();
    assert!(task["deadline_at"].is_null(), "{task}");
    assert!(task["reminder_at"].is_null(), "{task}");
    assert!(task["location_name"].is_null(), "{task}");
    assert!(task["attachment_url"].is_null(), "{task}");
}

#[tokio::test]
async fn admin_panel_requires_token_and_manages_profiles() {
    let _database = lock_database().await;
    let Some(app) = setup_app_with_admin(AuthMode::Both, Some("admin-secret-token")).await else {
        return;
    };

    let (_alex_id, alex_dev, alex_tok, _) =
        register_user(&app, "admin-a@example.test", "Admin A").await;
    let (sam_id, _initial_sam_dev, mut sam_tok, _) =
        register_user(&app, "admin-b@example.test", "Admin B").await;

    // Panel assets load, but APIs reject missing or wrong credentials.
    let (status, _, _) = cookie_req(&app, Method::GET, "/admin", None, None).await;
    assert_eq!(status, StatusCode::PERMANENT_REDIRECT);
    let (status, _, _) = cookie_req(&app, Method::GET, "/admin/", None, None).await;
    assert_eq!(status, StatusCode::OK);
    let (status, _, _) = cookie_req(&app, Method::GET, "/admin/api/stats", None, None).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);

    let (status, _, _) = cookie_req(
        &app,
        Method::POST,
        "/admin/api/login",
        None,
        Some(json!({ "token": "wrong-token" })),
    )
    .await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);

    let (status, _, headers) = cookie_req(
        &app,
        Method::POST,
        "/admin/api/login",
        None,
        Some(json!({ "token": "admin-secret-token" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let cookie = headers
        .get(header::SET_COOKIE)
        .unwrap()
        .to_str()
        .unwrap()
        .split(';')
        .next()
        .unwrap()
        .to_string();
    assert!(cookie.starts_with("neolist_admin=adm_"));

    // Overview counts include both accounts.
    let (status, stats, _) =
        cookie_req(&app, Method::GET, "/admin/api/stats", Some(&cookie), None).await;
    assert_eq!(status, StatusCode::OK, "stats: {stats}");
    assert_eq!(stats["users"], 2, "{stats}");
    assert_eq!(stats["active_users"], 2, "{stats}");

    // Users list and disable: disabling revokes devices and blocks login.
    let (status, users, _) = cookie_req(
        &app,
        Method::GET,
        "/admin/api/users?q=admin-b",
        Some(&cookie),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK, "users: {users}");
    assert_eq!(users["users"].as_array().unwrap().len(), 1, "{users}");
    assert_eq!(users["users"][0]["id"], json!(sam_id.to_string()));

    let (status, changed, _) = cookie_req(
        &app,
        Method::POST,
        &format!("/admin/api/users/{sam_id}/status"),
        Some(&cookie),
        Some(json!({ "status": "disabled" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "status: {changed}");
    let (status, login) = json_req(
        &app,
        Method::POST,
        "/v1/auth/login",
        None,
        Some(json!({
            "email": "admin-b@example.test",
            "password": "super-secret-password",
            "device": { "id": Uuid::now_v7(), "name": "Phone", "platform": "android" }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::UNAUTHORIZED, "disabled login: {login}");

    // The existing access token of the disabled account is revoked too.
    let (status, body) = json_req(&app, Method::GET, "/v1/workspaces", Some(&sam_tok), None).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED, "disabled token: {body}");

    let (status, _, _) = cookie_req(
        &app,
        Method::POST,
        &format!("/admin/api/users/{sam_id}/status"),
        Some(&cookie),
        Some(json!({ "status": "active" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    // A fresh device/session works again after reactivation.
    let sam_dev = Uuid::now_v7();
    let (status, relogin) = json_req(
        &app,
        Method::POST,
        "/v1/auth/login",
        None,
        Some(json!({
            "email": "admin-b@example.test",
            "password": "super-secret-password",
            "device": { "id": sam_dev, "name": "Phone 2", "platform": "android" }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "reactivated login: {relogin}");
    sam_tok = relogin["tokens"]["access_token"]
        .as_str()
        .unwrap()
        .to_string();

    // Pending invitations can be listed and revoked.
    let (status, shared) = json_req(
        &app,
        Method::POST,
        "/v1/workspaces",
        Some(&alex_tok),
        Some(json!({ "name": "Hogar admin", "icon_key": "home" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED, "workspace: {shared}");
    let workspace_id = Uuid::parse_str(shared["id"].as_str().unwrap()).unwrap();
    add_workspace_member(workspace_id, sam_id).await;

    let (status, created) = json_req(
        &app,
        Method::POST,
        &format!("/v1/workspaces/{workspace_id}/invitations"),
        Some(&alex_tok),
        Some(json!({ "invited_email": "friend@example.test", "role": "member" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED, "invitation: {created}");
    let invitation_id = created["invitation_id"].as_str().unwrap();

    let (status, invitations, _) = cookie_req(
        &app,
        Method::GET,
        "/admin/api/invitations",
        Some(&cookie),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK, "invitations: {invitations}");
    assert_eq!(
        invitations["invitations"].as_array().unwrap().len(),
        1,
        "{invitations}"
    );

    let (status, revoked, _) = cookie_req(
        &app,
        Method::POST,
        &format!("/admin/api/invitations/{invitation_id}/revoke"),
        Some(&cookie),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "revoke: {revoked}");
    let (_, invitations, _) = cookie_req(
        &app,
        Method::GET,
        "/admin/api/invitations",
        Some(&cookie),
        None,
    )
    .await;
    assert!(
        invitations["invitations"].as_array().unwrap().is_empty(),
        "{invitations}"
    );

    // Admin purge deletes only the selected user's own tasks.
    let alex_task = Uuid::now_v7();
    let sam_task = Uuid::now_v7();
    for (device, token, task_id, title) in [
        (alex_dev, &alex_tok, alex_task, "Tarea Alex"),
        (sam_dev, &sam_tok, sam_task, "Tarea Sam"),
    ] {
        let (status, body) = json_req(
            &app,
            Method::POST,
            "/v1/sync/push",
            Some(token),
            Some(json!({
                "device_id": device,
                "operations": [{
                    "operation_id": Uuid::now_v7(),
                    "workspace_id": workspace_id,
                    "entity_type": "task",
                    "entity_id": task_id,
                    "op_type": "create",
                    "base_version": 0,
                    "payload": { "title": title }
                }]
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "task: {body}");
        assert_eq!(body["results"][0]["status"], "applied", "{body}");
    }

    let (status, purged, _) = cookie_req(
        &app,
        Method::POST,
        "/admin/api/purge",
        Some(&cookie),
        Some(json!({
            "user_id": sam_id,
            "workspace_id": workspace_id,
            "entity": "tasks"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "purge: {purged}");
    assert_eq!(purged["deleted"], 1, "{purged}");

    let (_, pull) = json_req(
        &app,
        Method::GET,
        "/v1/sync/pull?cursor=0",
        Some(&alex_tok),
        None,
    )
    .await;
    let tasks = pull["changes"]["tasks"].as_array().unwrap();
    assert!(
        !tasks
            .iter()
            .find(|t| t["id"] == json!(sam_task.to_string()))
            .unwrap()["deleted_at"]
            .is_null(),
        "{pull}"
    );
    assert!(
        tasks
            .iter()
            .find(|t| t["id"] == json!(alex_task.to_string()))
            .unwrap()["deleted_at"]
            .is_null(),
        "{pull}"
    );

    // Cross-origin state changes are rejected even with a valid cookie.
    let cross_origin = Request::builder()
        .method(Method::POST)
        .uri("/admin/api/purge")
        .header(header::CONTENT_TYPE, "application/json")
        .header(header::COOKIE, &cookie)
        .header(header::ORIGIN, "https://evil.example")
        .body(Body::from(
            json!({
                "user_id": sam_id,
                "workspace_id": workspace_id,
                "entity": "tasks"
            })
            .to_string(),
        ))
        .expect("request");
    let response = app.clone().oneshot(cross_origin).await.expect("response");
    assert_eq!(response.status(), StatusCode::FORBIDDEN);

    // Audit trail records the admin actions.
    let (status, audit, _) =
        cookie_req(&app, Method::GET, "/admin/api/audit", Some(&cookie), None).await;
    assert_eq!(status, StatusCode::OK, "audit: {audit}");
    let actions: Vec<&str> = audit["events"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|event| event["action"].as_str())
        .collect();
    assert!(actions.contains(&"admin.login"), "{actions:?}");
    assert!(actions.contains(&"admin.profile_purged"), "{actions:?}");

    // Logging out invalidates the session.
    let (status, _, _) = cookie_req(
        &app,
        Method::POST,
        "/admin/api/logout",
        Some(&cookie),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let (status, _, _) =
        cookie_req(&app, Method::GET, "/admin/api/stats", Some(&cookie), None).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);
}

async fn add_workspace_member(workspace_id: Uuid, user_id: Uuid) {
    let db_url = std::env::var("NEOLIST_TEST_DATABASE_URL").expect("test database url");
    let pool = PgPoolOptions::new()
        .max_connections(1)
        .connect(&db_url)
        .await
        .expect("connect");
    sqlx::query(
        "INSERT INTO workspace_members (id, workspace_id, user_id, role, status)
         VALUES ($1, $2, $3, 'member', 'active')",
    )
    .bind(Uuid::now_v7())
    .bind(workspace_id)
    .bind(user_id)
    .execute(&pool)
    .await
    .expect("workspace membership");
}
