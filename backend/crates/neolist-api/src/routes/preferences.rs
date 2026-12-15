use axum::{extract::State, Json};
use serde::{Deserialize, Serialize};

use crate::error::ApiError;
use crate::extractors::AuthUser;
use crate::state::AppState;

const DEFAULT_DUE_HOUR: i32 = 9;
const DEFAULT_WEEK_START: &str = "monday";
const DEFAULT_TASK_VIEW: &str = "all";
const DEFAULT_QUIET_START: i32 = 23;
const DEFAULT_QUIET_END: i32 = 8;
const DEFAULT_TIME_FORMAT: &str = "24h";
const DEFAULT_DATE_FORMAT: &str = "dmy";
const DEFAULT_LANGUAGE: &str = "system";
const DEFAULT_ACCENT: &str = "coral";
const DEFAULT_NAV_TAB_ORDER: &str = "tasks,habits,lists,spaces";
const DEFAULT_HIDDEN_NAV_TABS: &str = "";
const NAV_TABS: [&str; 4] = ["tasks", "habits", "lists", "spaces"];
const DEFAULT_FAB_POSITION: &str = "right";
const DEFAULT_QUICK_ADD_ACTIONS: &str =
    "space:1,assignee:0,priority:0,date:1,reminder:0,labels:1,deadline:0,location:0,attachment:0";
const QUICK_ADD_KEYS: [&str; 9] = [
    "space",
    "assignee",
    "priority",
    "date",
    "reminder",
    "labels",
    "deadline",
    "location",
    "attachment",
];

#[derive(Debug, Serialize)]
pub struct PreferencesResponse {
    pub theme: String,
    pub default_due_hour: i32,
    pub week_start: String,
    pub default_task_view: String,
    pub quiet_hours_enabled: bool,
    pub quiet_hours_start: i32,
    pub quiet_hours_end: i32,
    pub notification_sound: bool,
    pub notification_vibration: bool,
    pub time_format: String,
    pub date_format: String,
    pub language: String,
    pub accent_color: String,
    pub relative_dates: bool,
    pub day_start_hour: i32,
    pub nav_tab_order: String,
    pub hidden_nav_tabs: String,
    pub nav_task_badge: bool,
    pub fab_position: String,
    pub quick_add_actions: String,
}

#[derive(Debug, Deserialize)]
pub struct UpdatePreferencesRequest {
    pub theme: String,
    #[serde(default)]
    pub default_due_hour: Option<i32>,
    #[serde(default)]
    pub week_start: Option<String>,
    #[serde(default)]
    pub default_task_view: Option<String>,
    #[serde(default)]
    pub quiet_hours_enabled: Option<bool>,
    #[serde(default)]
    pub quiet_hours_start: Option<i32>,
    #[serde(default)]
    pub quiet_hours_end: Option<i32>,
    #[serde(default)]
    pub notification_sound: Option<bool>,
    #[serde(default)]
    pub notification_vibration: Option<bool>,
    #[serde(default)]
    pub time_format: Option<String>,
    #[serde(default)]
    pub date_format: Option<String>,
    #[serde(default)]
    pub language: Option<String>,
    #[serde(default)]
    pub accent_color: Option<String>,
    #[serde(default)]
    pub relative_dates: Option<bool>,
    #[serde(default)]
    pub day_start_hour: Option<i32>,
    #[serde(default)]
    pub nav_tab_order: Option<String>,
    #[serde(default)]
    pub hidden_nav_tabs: Option<String>,
    #[serde(default)]
    pub nav_task_badge: Option<bool>,
    #[serde(default)]
    pub fab_position: Option<String>,
    #[serde(default)]
    pub quick_add_actions: Option<String>,
}

#[derive(sqlx::FromRow)]
struct PreferencesRow {
    theme: String,
    default_due_hour: i32,
    week_start: String,
    default_task_view: String,
    quiet_hours_enabled: bool,
    quiet_hours_start: i32,
    quiet_hours_end: i32,
    notification_sound: bool,
    notification_vibration: bool,
    time_format: String,
    date_format: String,
    language: String,
    accent_color: String,
    relative_dates: bool,
    day_start_hour: i32,
    nav_tab_order: String,
    hidden_nav_tabs: String,
    nav_task_badge: bool,
    fab_position: String,
    quick_add_actions: String,
}

fn defaults() -> PreferencesRow {
    PreferencesRow {
        theme: "system".to_owned(),
        default_due_hour: DEFAULT_DUE_HOUR,
        week_start: DEFAULT_WEEK_START.to_owned(),
        default_task_view: DEFAULT_TASK_VIEW.to_owned(),
        quiet_hours_enabled: false,
        quiet_hours_start: DEFAULT_QUIET_START,
        quiet_hours_end: DEFAULT_QUIET_END,
        notification_sound: true,
        notification_vibration: true,
        time_format: DEFAULT_TIME_FORMAT.to_owned(),
        date_format: DEFAULT_DATE_FORMAT.to_owned(),
        language: DEFAULT_LANGUAGE.to_owned(),
        accent_color: DEFAULT_ACCENT.to_owned(),
        relative_dates: true,
        day_start_hour: 0,
        nav_tab_order: DEFAULT_NAV_TAB_ORDER.to_owned(),
        hidden_nav_tabs: DEFAULT_HIDDEN_NAV_TABS.to_owned(),
        nav_task_badge: true,
        fab_position: DEFAULT_FAB_POSITION.to_owned(),
        quick_add_actions: DEFAULT_QUICK_ADD_ACTIONS.to_owned(),
    }
}

fn validate_theme(theme: &str) -> Result<&str, ApiError> {
    match theme {
        "system" | "light" | "dark" => Ok(theme),
        _ => Err(ApiError::validation("theme must be system, light or dark")),
    }
}

fn validate_hour(hour: i32, field: &str) -> Result<i32, ApiError> {
    if (0..=23).contains(&hour) {
        Ok(hour)
    } else {
        Err(ApiError::validation(format!(
            "{field} must be between 0 and 23"
        )))
    }
}

fn validate_week_start(value: &str) -> Result<&str, ApiError> {
    match value {
        "monday" | "sunday" => Ok(value),
        _ => Err(ApiError::validation("week_start must be monday or sunday")),
    }
}

fn validate_task_view(value: &str) -> Result<&str, ApiError> {
    match value {
        "today" | "all" | "calendar" => Ok(value),
        _ => Err(ApiError::validation(
            "default_task_view must be today, all or calendar",
        )),
    }
}

fn validate_time_format(value: &str) -> Result<&str, ApiError> {
    match value {
        "24h" | "12h" => Ok(value),
        _ => Err(ApiError::validation("time_format must be 24h or 12h")),
    }
}

fn validate_date_format(value: &str) -> Result<&str, ApiError> {
    match value {
        "dmy" | "mdy" => Ok(value),
        _ => Err(ApiError::validation("date_format must be dmy or mdy")),
    }
}

fn validate_language(value: &str) -> Result<&str, ApiError> {
    match value {
        "system" | "es" | "en" => Ok(value),
        _ => Err(ApiError::validation("language must be system, es or en")),
    }
}

fn validate_accent(value: &str) -> Result<&str, ApiError> {
    match value {
        "system" | "coral" | "emerald" | "blue" | "indigo" | "violet" | "amber" | "rose"
        | "teal" => Ok(value),
        _ => Err(ApiError::validation(
            "accent_color must be system, coral, emerald, blue, indigo, violet, amber, rose or teal",
        )),
    }
}

fn validate_nav_tab_order(value: &str) -> Result<String, ApiError> {
    let items: Vec<&str> = value
        .trim()
        .split(',')
        .map(str::trim)
        .filter(|item| !item.is_empty())
        .collect();
    if items.len() != NAV_TABS.len()
        || NAV_TABS
            .iter()
            .any(|tab| items.iter().filter(|item| **item == *tab).count() != 1)
    {
        return Err(ApiError::validation(
            "nav_tab_order must contain tasks, habits, lists and spaces exactly once",
        ));
    }
    Ok(items.join(","))
}

fn validate_hidden_nav_tabs(value: &str) -> Result<String, ApiError> {
    let trimmed = value.trim();
    if trimmed.is_empty() {
        return Ok(String::new());
    }
    let mut selected = Vec::new();
    for item in trimmed.split(',').map(str::trim) {
        if !NAV_TABS.contains(&item) || selected.contains(&item) {
            return Err(ApiError::validation(
                "hidden_nav_tabs must be a comma-separated subset of tasks, habits, lists, spaces",
            ));
        }
        selected.push(item);
    }
    Ok(NAV_TABS
        .iter()
        .filter(|tab| selected.contains(tab))
        .copied()
        .collect::<Vec<_>>()
        .join(","))
}

fn validate_fab_position(value: &str) -> Result<&str, ApiError> {
    match value {
        "left" | "center" | "right" => Ok(value),
        _ => Err(ApiError::validation(
            "fab_position must be left, center or right",
        )),
    }
}

fn validate_quick_add_actions(value: &str) -> Result<String, ApiError> {
    let mut seen: Vec<&str> = Vec::new();
    let mut items: Vec<&str> = Vec::new();
    for entry in value.trim().split(',') {
        let (key, flag) = entry.split_once(':').ok_or_else(|| {
            ApiError::validation("quick_add_actions entries must be key:0 or key:1")
        })?;
        if !QUICK_ADD_KEYS.contains(&key) || (flag != "0" && flag != "1") || seen.contains(&key) {
            return Err(ApiError::validation(
                "quick_add_actions must list each action once with a 0/1 flag",
            ));
        }
        seen.push(key);
        items.push(entry);
    }
    if items.len() != QUICK_ADD_KEYS.len() {
        return Err(ApiError::validation(
            "quick_add_actions must include all actions exactly once",
        ));
    }
    Ok(items.join(","))
}

pub async fn get_preferences(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Result<Json<PreferencesResponse>, ApiError> {
    let row: Option<PreferencesRow> = sqlx::query_as(
        "SELECT theme, default_due_hour, week_start, default_task_view,
                quiet_hours_enabled, quiet_hours_start, quiet_hours_end,
                notification_sound, notification_vibration,
                time_format, date_format, language, accent_color, relative_dates, day_start_hour,
                nav_tab_order, hidden_nav_tabs, nav_task_badge, fab_position,
                quick_add_actions
         FROM user_preferences WHERE user_id = $1",
    )
    .bind(auth.user_id)
    .fetch_optional(&state.pool)
    .await?;
    let row = row.unwrap_or_else(defaults);
    Ok(Json(PreferencesResponse {
        theme: row.theme,
        default_due_hour: row.default_due_hour,
        week_start: row.week_start,
        default_task_view: row.default_task_view,
        quiet_hours_enabled: row.quiet_hours_enabled,
        quiet_hours_start: row.quiet_hours_start,
        quiet_hours_end: row.quiet_hours_end,
        notification_sound: row.notification_sound,
        notification_vibration: row.notification_vibration,
        time_format: row.time_format,
        date_format: row.date_format,
        language: row.language,
        accent_color: row.accent_color,
        relative_dates: row.relative_dates,
        day_start_hour: row.day_start_hour,
        nav_tab_order: row.nav_tab_order,
        hidden_nav_tabs: row.hidden_nav_tabs,
        nav_task_badge: row.nav_task_badge,
        fab_position: row.fab_position,
        quick_add_actions: row.quick_add_actions,
    }))
}

pub async fn update_preferences(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(request): Json<UpdatePreferencesRequest>,
) -> Result<Json<PreferencesResponse>, ApiError> {
    let theme = validate_theme(request.theme.trim())?;
    let default_due_hour = match request.default_due_hour {
        Some(hour) => Some(validate_hour(hour, "default_due_hour")?),
        None => None,
    };
    let week_start = match request.week_start.as_deref().map(str::trim) {
        Some(value) => Some(validate_week_start(value)?),
        None => None,
    };
    let default_task_view = match request.default_task_view.as_deref().map(str::trim) {
        Some(value) => Some(validate_task_view(value)?),
        None => None,
    };
    let quiet_hours_start = match request.quiet_hours_start {
        Some(hour) => Some(validate_hour(hour, "quiet_hours_start")?),
        None => None,
    };
    let quiet_hours_end = match request.quiet_hours_end {
        Some(hour) => Some(validate_hour(hour, "quiet_hours_end")?),
        None => None,
    };
    let time_format = match request.time_format.as_deref().map(str::trim) {
        Some(value) => Some(validate_time_format(value)?),
        None => None,
    };
    let date_format = match request.date_format.as_deref().map(str::trim) {
        Some(value) => Some(validate_date_format(value)?),
        None => None,
    };
    let language = match request.language.as_deref().map(str::trim) {
        Some(value) => Some(validate_language(value)?),
        None => None,
    };
    let accent_color = match request.accent_color.as_deref().map(str::trim) {
        Some(value) => Some(validate_accent(value)?),
        None => None,
    };
    let day_start_hour = match request.day_start_hour {
        Some(hour) => Some(validate_hour(hour, "day_start_hour")?),
        None => None,
    };
    let nav_tab_order = match request.nav_tab_order.as_deref().map(str::trim) {
        Some(value) if !value.is_empty() => Some(validate_nav_tab_order(value)?),
        _ => None,
    };
    let hidden_nav_tabs = match request.hidden_nav_tabs.as_deref() {
        Some(value) => Some(validate_hidden_nav_tabs(value)?),
        None => None,
    };
    let fab_position = match request.fab_position.as_deref().map(str::trim) {
        Some(value) => Some(validate_fab_position(value)?),
        None => None,
    };
    let quick_add_actions = match request.quick_add_actions.as_deref().map(str::trim) {
        Some(value) => Some(validate_quick_add_actions(value)?),
        None => None,
    };

    let row: PreferencesRow = sqlx::query_as(
        "INSERT INTO user_preferences (
            user_id, theme, default_due_hour, week_start, default_task_view,
            quiet_hours_enabled, quiet_hours_start, quiet_hours_end,
            notification_sound, notification_vibration,
            time_format, date_format, language, accent_color, relative_dates, day_start_hour,
            nav_tab_order, hidden_nav_tabs, nav_task_badge, fab_position, quick_add_actions
         )
         VALUES ($1, $2, COALESCE($3::integer, 9), COALESCE($4::text, 'monday'),
                 COALESCE($5::text, 'all'), COALESCE($6::boolean, false),
                 COALESCE($7::integer, 23), COALESCE($8::integer, 8),
                 COALESCE($9::boolean, true), COALESCE($10::boolean, true),
                 COALESCE($11::text, '24h'), COALESCE($12::text, 'dmy'),
                 COALESCE($13::text, 'system'), COALESCE($14::text, 'coral'),
                 COALESCE($15::boolean, true), COALESCE($16::integer, 0),
                 COALESCE($17::text, 'tasks,habits,lists,spaces'), COALESCE($18::text, ''),
                 COALESCE($19::boolean, true), COALESCE($20::text, 'right'),
                 COALESCE($21::text, 'space:1,assignee:0,priority:0,date:1,reminder:0,labels:1,deadline:0,location:0,attachment:0'))
         ON CONFLICT (user_id) DO UPDATE
            SET theme = EXCLUDED.theme,
                default_due_hour = COALESCE($3::integer, user_preferences.default_due_hour),
                week_start = COALESCE($4::text, user_preferences.week_start),
                default_task_view = COALESCE($5::text, user_preferences.default_task_view),
                quiet_hours_enabled = COALESCE($6::boolean, user_preferences.quiet_hours_enabled),
                quiet_hours_start = COALESCE($7::integer, user_preferences.quiet_hours_start),
                quiet_hours_end = COALESCE($8::integer, user_preferences.quiet_hours_end),
                notification_sound = COALESCE($9::boolean, user_preferences.notification_sound),
                notification_vibration = COALESCE($10::boolean, user_preferences.notification_vibration),
                time_format = COALESCE($11::text, user_preferences.time_format),
                date_format = COALESCE($12::text, user_preferences.date_format),
                language = COALESCE($13::text, user_preferences.language),
                accent_color = COALESCE($14::text, user_preferences.accent_color),
                relative_dates = COALESCE($15::boolean, user_preferences.relative_dates),
                day_start_hour = COALESCE($16::integer, user_preferences.day_start_hour),
                nav_tab_order = COALESCE($17::text, user_preferences.nav_tab_order),
                hidden_nav_tabs = COALESCE($18::text, user_preferences.hidden_nav_tabs),
                nav_task_badge = COALESCE($19::boolean, user_preferences.nav_task_badge),
                fab_position = COALESCE($20::text, user_preferences.fab_position),
                quick_add_actions = COALESCE($21::text, user_preferences.quick_add_actions),
                updated_at = now()
         RETURNING theme, default_due_hour, week_start, default_task_view,
                   quiet_hours_enabled, quiet_hours_start, quiet_hours_end,
                   notification_sound, notification_vibration,
                   time_format, date_format, language, accent_color, relative_dates,
                   day_start_hour, nav_tab_order, hidden_nav_tabs, nav_task_badge, fab_position,
                   quick_add_actions",
    )
    .bind(auth.user_id)
    .bind(theme)
    .bind(default_due_hour)
    .bind(week_start)
    .bind(default_task_view)
    .bind(request.quiet_hours_enabled)
    .bind(quiet_hours_start)
    .bind(quiet_hours_end)
    .bind(request.notification_sound)
    .bind(request.notification_vibration)
    .bind(time_format)
    .bind(date_format)
    .bind(language)
    .bind(accent_color)
    .bind(request.relative_dates)
    .bind(day_start_hour)
    .bind(nav_tab_order)
    .bind(hidden_nav_tabs)
    .bind(request.nav_task_badge)
    .bind(fab_position)
    .bind(quick_add_actions)
    .fetch_one(&state.pool)
    .await?;

    Ok(Json(PreferencesResponse {
        theme: row.theme,
        default_due_hour: row.default_due_hour,
        week_start: row.week_start,
        default_task_view: row.default_task_view,
        quiet_hours_enabled: row.quiet_hours_enabled,
        quiet_hours_start: row.quiet_hours_start,
        quiet_hours_end: row.quiet_hours_end,
        notification_sound: row.notification_sound,
        notification_vibration: row.notification_vibration,
        time_format: row.time_format,
        date_format: row.date_format,
        language: row.language,
        accent_color: row.accent_color,
        relative_dates: row.relative_dates,
        day_start_hour: row.day_start_hour,
        nav_tab_order: row.nav_tab_order,
        hidden_nav_tabs: row.hidden_nav_tabs,
        nav_task_badge: row.nav_task_badge,
        fab_position: row.fab_position,
        quick_add_actions: row.quick_add_actions,
    }))
}
