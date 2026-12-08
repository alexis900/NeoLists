-- Workspace labels: shared, coloured tags that can be attached to tasks.

CREATE TABLE labels (
    id              UUID PRIMARY KEY,
    workspace_id    UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    name            TEXT NOT NULL CHECK (char_length(trim(name)) BETWEEN 1 AND 40),
    color_key       TEXT NOT NULL DEFAULT 'emerald',
    version         BIGINT NOT NULL DEFAULT 1,
    server_seq      BIGINT NOT NULL DEFAULT nextval('sync_global_seq'),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at      TIMESTAMPTZ
);

CREATE UNIQUE INDEX labels_workspace_name
    ON labels (workspace_id, lower(name))
    WHERE deleted_at IS NULL;
CREATE INDEX idx_labels_workspace_seq ON labels (workspace_id, server_seq);

CREATE TABLE task_labels (
    task_id         UUID NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    label_id        UUID NOT NULL REFERENCES labels(id) ON DELETE CASCADE,
    workspace_id    UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    PRIMARY KEY (task_id, label_id)
);

CREATE INDEX idx_task_labels_label ON task_labels (label_id);

ALTER TABLE sync_operation_ledger
    DROP CONSTRAINT sync_operation_ledger_entity_type_check;
ALTER TABLE sync_operation_ledger
    ADD CONSTRAINT sync_operation_ledger_entity_type_check
    CHECK (entity_type IN ('workspace', 'task', 'list', 'list_item', 'label'));
