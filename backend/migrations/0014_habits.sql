-- Habits: a task can be marked as a habit with a daily target, and each
-- completion is an append-only entry with an amount (pages, glasses, minutes).
-- Entries add up, so two devices registering progress never overwrite each
-- other.

ALTER TABLE tasks
    ADD COLUMN is_habit     BOOLEAN NOT NULL DEFAULT false,
    -- build: progress adds up to the target. quit: every entry is a relapse.
    ADD COLUMN habit_kind   TEXT NOT NULL DEFAULT 'build'
                            CHECK (habit_kind IN ('build', 'quit')),
    ADD COLUMN habit_target INTEGER CHECK (habit_target IS NULL OR habit_target BETWEEN 1 AND 100000),
    ADD COLUMN habit_unit   TEXT CHECK (habit_unit IS NULL OR char_length(habit_unit) BETWEEN 1 AND 24);

CREATE TABLE habit_entries (
    id                 UUID PRIMARY KEY,
    workspace_id       UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    task_id            UUID NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    entry_date         DATE NOT NULL,
    amount             INTEGER NOT NULL CHECK (amount BETWEEN 1 AND 100000),
    created_by_user_id UUID NOT NULL REFERENCES users(id),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at         TIMESTAMPTZ,
    server_seq         BIGINT NOT NULL DEFAULT nextval('sync_global_seq')
);

CREATE INDEX idx_habit_entries_workspace_seq ON habit_entries (workspace_id, server_seq);
CREATE INDEX idx_habit_entries_task_date
    ON habit_entries (task_id, entry_date)
    WHERE deleted_at IS NULL;

ALTER TABLE sync_operation_ledger
    DROP CONSTRAINT sync_operation_ledger_entity_type_check;

ALTER TABLE sync_operation_ledger
    ADD CONSTRAINT sync_operation_ledger_entity_type_check
    CHECK (entity_type IN ('workspace', 'task', 'list', 'list_item', 'label', 'habit_entry'));
