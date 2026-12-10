-- Esquema PostgreSQL de referencia de NeoList (base de M1)
-- Refleja backend/migrations/0001_initial_schema.sql

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- Secuencia monotónica global para los cursores de delta sync.
-- Una secuencia compartida por las tablas sincronizadas permite al cliente hacer
-- pull de todos sus espacios con un solo cursor, filtrando por membresía activa.
CREATE SEQUENCE IF NOT EXISTS sync_global_seq START 1;

-- ============================================================================
-- 1. Usuarios y autenticación modular (independiente de NeoID)
-- ============================================================================

CREATE TABLE users (
    id              UUID PRIMARY KEY,
    email           TEXT UNIQUE,
    display_name    TEXT NOT NULL CHECK (char_length(trim(display_name)) BETWEEN 1 AND 80),
    avatar_color    TEXT NOT NULL DEFAULT 'emerald',
    status          TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'disabled')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE auth_identities (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider            TEXT NOT NULL CHECK (provider IN ('local_password', 'oidc_neoid')),
    provider_subject    TEXT NOT NULL,
    password_hash       TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (provider, provider_subject),
    CHECK (
        (provider = 'local_password' AND password_hash IS NOT NULL)
        OR (provider <> 'local_password')
    )
);

CREATE TABLE devices (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name            TEXT NOT NULL CHECK (char_length(trim(name)) BETWEEN 1 AND 100),
    platform        TEXT NOT NULL CHECK (platform IN ('android', 'web', 'cli')),
    app_version     TEXT NOT NULL DEFAULT '0.1.0',
    last_seen_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_devices_user_active ON devices (user_id) WHERE revoked_at IS NULL;

CREATE TABLE refresh_sessions (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id       UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    family_id       UUID NOT NULL,
    token_hash      TEXT NOT NULL UNIQUE,
    expires_at      TIMESTAMPTZ NOT NULL,
    rotated_at      TIMESTAMPTZ,
    revoked_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_refresh_sessions_family ON refresh_sessions (family_id);
CREATE INDEX idx_refresh_sessions_device ON refresh_sessions (device_id) WHERE revoked_at IS NULL;

-- ============================================================================
-- 2. Espacios, miembros e invitaciones
-- ============================================================================

CREATE TABLE workspaces (
    id              UUID PRIMARY KEY,
    kind            TEXT NOT NULL CHECK (kind IN ('personal', 'shared')),
    name            TEXT NOT NULL CHECK (char_length(trim(name)) BETWEEN 1 AND 80),
    icon_key        TEXT NOT NULL DEFAULT 'list',
    owner_user_id   UUID NOT NULL REFERENCES users(id),
    version         BIGINT NOT NULL DEFAULT 1,
    server_seq      BIGINT NOT NULL DEFAULT nextval('sync_global_seq'),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at      TIMESTAMPTZ
);

-- Como máximo un workspace personal activo por usuario
CREATE UNIQUE INDEX idx_one_personal_workspace_per_user
    ON workspaces (owner_user_id)
    WHERE kind = 'personal' AND deleted_at IS NULL;

CREATE INDEX idx_workspaces_server_seq ON workspaces (server_seq);

CREATE TABLE workspace_members (
    id              UUID PRIMARY KEY,
    workspace_id    UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role            TEXT NOT NULL CHECK (role IN ('owner', 'admin', 'member', 'viewer')),
    status          TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'removed', 'left')),
    joined_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    version         BIGINT NOT NULL DEFAULT 1,
    server_seq      BIGINT NOT NULL DEFAULT nextval('sync_global_seq'),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at      TIMESTAMPTZ
);

CREATE UNIQUE INDEX idx_workspace_members_unique_active
    ON workspace_members (workspace_id, user_id)
    WHERE status = 'active' AND deleted_at IS NULL;

CREATE INDEX idx_workspace_members_user ON workspace_members (user_id, workspace_id);
CREATE INDEX idx_workspace_members_seq ON workspace_members (workspace_id, server_seq);

CREATE TABLE invitations (
    id                  UUID PRIMARY KEY,
    workspace_id        UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    invited_by_user_id  UUID NOT NULL REFERENCES users(id),
    invited_email       TEXT,
    role                TEXT NOT NULL CHECK (role IN ('admin', 'member', 'viewer')),
    token_hash          TEXT NOT NULL UNIQUE,
    status              TEXT NOT NULL DEFAULT 'pending'
                        CHECK (status IN ('pending', 'accepted', 'revoked', 'expired')),
    accepted_by_user_id UUID REFERENCES users(id),
    expires_at          TIMESTAMPTZ NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_invitations_workspace_pending
    ON invitations (workspace_id) WHERE status = 'pending';

-- ============================================================================
-- 3. Tareas, listas e ítems
-- ============================================================================

CREATE TABLE tasks (
    id                      UUID PRIMARY KEY,
    workspace_id            UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    created_by_user_id      UUID NOT NULL REFERENCES users(id),
    assigned_to_user_id     UUID REFERENCES users(id),
    updated_by_user_id      UUID NOT NULL REFERENCES users(id),
    title                   TEXT NOT NULL CHECK (char_length(trim(title)) BETWEEN 1 AND 300),
    notes                   TEXT NOT NULL DEFAULT '' CHECK (char_length(notes) <= 10000),
    status                  TEXT NOT NULL DEFAULT 'open' CHECK (status IN ('open', 'completed')),
    priority                TEXT NOT NULL DEFAULT 'none' CHECK (priority IN ('none', 'low', 'medium', 'high')),
    due_at                  TIMESTAMPTZ,
    completed_at            TIMESTAMPTZ,
    completed_by_user_id    UUID REFERENCES users(id),
    position                DOUBLE PRECISION NOT NULL DEFAULT 0,
    parent_task_id          UUID REFERENCES tasks(id) ON DELETE CASCADE,
    recurrence              TEXT CHECK (
        recurrence IS NULL
        OR recurrence IN ('daily', 'weekdays', 'weekly', 'monthly', 'yearly')
    ),
    version                 BIGINT NOT NULL DEFAULT 1,
    server_seq              BIGINT NOT NULL DEFAULT nextval('sync_global_seq'),
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at              TIMESTAMPTZ,
    CONSTRAINT tasks_not_own_parent CHECK (parent_task_id IS NULL OR parent_task_id <> id)
);

CREATE INDEX idx_tasks_workspace_seq ON tasks (workspace_id, server_seq);
CREATE INDEX idx_tasks_workspace_active ON tasks (workspace_id, status, due_at) WHERE deleted_at IS NULL;
CREATE INDEX idx_tasks_parent ON tasks (parent_task_id)
    WHERE parent_task_id IS NOT NULL AND deleted_at IS NULL;

CREATE TABLE lists (
    id                  UUID PRIMARY KEY,
    workspace_id        UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    created_by_user_id  UUID NOT NULL REFERENCES users(id),
    updated_by_user_id  UUID NOT NULL REFERENCES users(id),
    title               TEXT NOT NULL CHECK (char_length(trim(title)) BETWEEN 1 AND 120),
    kind                TEXT NOT NULL DEFAULT 'checklist' CHECK (kind IN ('checklist', 'shopping')),
    color_key           TEXT NOT NULL DEFAULT 'emerald',
    archived_at         TIMESTAMPTZ,
    version             BIGINT NOT NULL DEFAULT 1,
    server_seq          BIGINT NOT NULL DEFAULT nextval('sync_global_seq'),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at          TIMESTAMPTZ
);

CREATE INDEX idx_lists_workspace_seq ON lists (workspace_id, server_seq);

CREATE TABLE list_items (
    id                  UUID PRIMARY KEY,
    list_id             UUID NOT NULL REFERENCES lists(id) ON DELETE CASCADE,
    workspace_id        UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    created_by_user_id  UUID NOT NULL REFERENCES users(id),
    updated_by_user_id  UUID NOT NULL REFERENCES users(id),
    label               TEXT NOT NULL CHECK (char_length(trim(label)) BETWEEN 1 AND 240),
    quantity_text       TEXT CHECK (quantity_text IS NULL OR char_length(quantity_text) <= 40),
    category            TEXT CHECK (category IS NULL OR char_length(category) <= 60),
    is_checked          BOOLEAN NOT NULL DEFAULT false,
    checked_at          TIMESTAMPTZ,
    checked_by_user_id  UUID REFERENCES users(id),
    position            DOUBLE PRECISION NOT NULL DEFAULT 0,
    version             BIGINT NOT NULL DEFAULT 1,
    server_seq          BIGINT NOT NULL DEFAULT nextval('sync_global_seq'),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at          TIMESTAMPTZ
);

CREATE INDEX idx_list_items_workspace_seq ON list_items (workspace_id, server_seq);
CREATE INDEX idx_list_items_list_active ON list_items (list_id, is_checked, position) WHERE deleted_at IS NULL;

CREATE TABLE labels (
    id                  UUID PRIMARY KEY,
    workspace_id        UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    name                TEXT NOT NULL CHECK (char_length(trim(name)) BETWEEN 1 AND 40),
    color_key           TEXT NOT NULL DEFAULT 'emerald',
    version             BIGINT NOT NULL DEFAULT 1,
    server_seq          BIGINT NOT NULL DEFAULT nextval('sync_global_seq'),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at          TIMESTAMPTZ
);

CREATE UNIQUE INDEX labels_workspace_name
    ON labels (workspace_id, lower(name))
    WHERE deleted_at IS NULL;
CREATE INDEX idx_labels_workspace_seq ON labels (workspace_id, server_seq);

CREATE TABLE task_labels (
    task_id             UUID NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    label_id            UUID NOT NULL REFERENCES labels(id) ON DELETE CASCADE,
    workspace_id        UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    PRIMARY KEY (task_id, label_id)
);

CREATE INDEX idx_task_labels_label ON task_labels (label_id);

-- ============================================================================
-- 4. Ledger de operaciones de sync (idempotencia)
-- ============================================================================

CREATE TABLE sync_operation_ledger (
    workspace_id            UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    operation_id            UUID NOT NULL,
    user_id                 UUID NOT NULL REFERENCES users(id),
    device_id               UUID NOT NULL REFERENCES devices(id),
    entity_type             TEXT NOT NULL CHECK (entity_type IN ('workspace', 'task', 'list', 'list_item', 'label')),
    entity_id               UUID NOT NULL,
    op_type                 TEXT NOT NULL CHECK (op_type IN ('create', 'update', 'delete')),
    result_status           TEXT NOT NULL CHECK (result_status IN ('applied', 'conflict_resolved', 'rejected')),
    resulting_version       BIGINT,
    resulting_server_seq    BIGINT,
    response_json           JSONB NOT NULL,
    processed_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (workspace_id, operation_id)
);

CREATE INDEX idx_sync_ledger_processed_at ON sync_operation_ledger (processed_at);

-- Tombstones are purged after the retention window; the highest purged
-- server_seq becomes the floor below which clients must resynchronise.
CREATE TABLE sync_compaction (
    id                   SMALLINT PRIMARY KEY CHECK (id = 1),
    compacted_server_seq BIGINT NOT NULL DEFAULT 0,
    compacted_at         TIMESTAMPTZ
);

INSERT INTO sync_compaction (id) VALUES (1);

CREATE TABLE audit_events (
    id          UUID PRIMARY KEY,
    actor_id    UUID REFERENCES users(id) ON DELETE SET NULL,
    action      TEXT NOT NULL,
    target_type TEXT,
    target_id   UUID,
    detail      JSONB NOT NULL DEFAULT '{}'::jsonb,
    ip          TEXT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_audit_events_created_at ON audit_events (created_at DESC);
CREATE INDEX idx_audit_events_actor ON audit_events (actor_id, created_at DESC);
