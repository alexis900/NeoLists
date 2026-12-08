use neolist_domain::{SyncConflict, SyncOpResult, SyncOpResultStatus};
use serde_json::Value;
use uuid::Uuid;

pub(super) fn applied(operation_id: Uuid, entity_version: i64, server_seq: i64) -> SyncOpResult {
    SyncOpResult {
        operation_id,
        status: SyncOpResultStatus::Applied,
        entity_version: Some(entity_version),
        server_seq: Some(server_seq),
        error_code: None,
        error_message: None,
        conflict: None,
    }
}

pub(super) fn conflict_resolved(
    operation_id: Uuid,
    entity_version: i64,
    server_seq: i64,
    reason: &str,
    server_entity: Value,
) -> SyncOpResult {
    SyncOpResult {
        operation_id,
        status: SyncOpResultStatus::ConflictResolved,
        entity_version: Some(entity_version),
        server_seq: Some(server_seq),
        error_code: None,
        error_message: None,
        conflict: Some(SyncConflict {
            reason: reason.to_string(),
            server_entity,
        }),
    }
}

pub(super) fn rejected(operation_id: Uuid, code: &str, msg: impl Into<String>) -> SyncOpResult {
    SyncOpResult {
        operation_id,
        status: SyncOpResultStatus::Rejected,
        entity_version: None,
        server_seq: None,
        error_code: Some(code.to_string()),
        error_message: Some(msg.into()),
        conflict: None,
    }
}
