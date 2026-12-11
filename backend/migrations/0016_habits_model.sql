-- F0 of the Habit Tracker: dedicated entities for habits, their categories,
-- completions and reminders. Personal habits have no workspace; shared ones
-- belong to one. Completions are append-only events, so progress adds up.

CREATE TABLE habit_categories (
    id            UUID PRIMARY KEY,
    workspace_id  UUID REFERENCES workspaces(id) ON DELETE CASCADE,
    owner_user_id UUID NOT NULL REFERENCES users(id),
    name          TEXT NOT NULL CHECK (char_length(name) BETWEEN 1 AND 40),
    color_key     TEXT NOT NULL DEFAULT 'emerald',
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at    TIMESTAMPTZ,
    server_seq    BIGINT NOT NULL DEFAULT nextval('sync_global_seq'),
    CHECK (workspace_id IS NOT NULL OR owner_user_id IS NOT NULL)
);

CREATE INDEX idx_habit_categories_owner ON habit_categories (owner_user_id, server_seq);
CREATE INDEX idx_habit_categories_workspace ON habit_categories (workspace_id, server_seq);

CREATE TABLE habits (
    id              UUID PRIMARY KEY,
    workspace_id    UUID REFERENCES workspaces(id) ON DELETE CASCADE,
    owner_user_id   UUID NOT NULL REFERENCES users(id),
    category_id     UUID REFERENCES habit_categories(id) ON DELETE SET NULL,
    name            TEXT NOT NULL CHECK (char_length(name) BETWEEN 1 AND 120),
    description     TEXT NOT NULL DEFAULT '',
    icon_key        TEXT NOT NULL DEFAULT 'habit',
    color_key       TEXT NOT NULL DEFAULT 'emerald',
    -- build: progress adds up. quit: every completion is a relapse.
    kind            TEXT NOT NULL DEFAULT 'build' CHECK (kind IN ('build', 'quit')),
    unit            TEXT CHECK (unit IS NULL OR char_length(unit) BETWEEN 1 AND 24),
    target          INTEGER CHECK (target IS NULL OR target BETWEEN 1 AND 100000),
    goal_scope      TEXT NOT NULL DEFAULT 'individual'
                    CHECK (goal_scope IN ('individual', 'collective')),
    frequency       TEXT NOT NULL DEFAULT 'daily'
                    CHECK (frequency IN ('daily', 'weekly', 'monthly', 'custom')),
    days_of_week    SMALLINT[],
    times_per_period INTEGER CHECK (times_per_period IS NULL OR times_per_period BETWEEN 1 AND 31),
    interval_days   INTEGER CHECK (interval_days IS NULL OR interval_days BETWEEN 1 AND 365),
    starts_on       DATE NOT NULL DEFAULT CURRENT_DATE,
    ends_on         DATE,
    status          TEXT NOT NULL DEFAULT 'active'
                    CHECK (status IN ('active', 'paused', 'archived')),
    version         BIGINT NOT NULL DEFAULT 1,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at      TIMESTAMPTZ,
    server_seq      BIGINT NOT NULL DEFAULT nextval('sync_global_seq'),
    CHECK (ends_on IS NULL OR ends_on >= starts_on)
);

CREATE INDEX idx_habits_owner ON habits (owner_user_id, server_seq);
CREATE INDEX idx_habits_workspace ON habits (workspace_id, server_seq);

CREATE TABLE habit_completions (
    id           UUID PRIMARY KEY,
    habit_id     UUID NOT NULL REFERENCES habits(id) ON DELETE CASCADE,
    workspace_id UUID REFERENCES workspaces(id) ON DELETE CASCADE,
    user_id      UUID NOT NULL REFERENCES users(id),
    -- Local date the effort belongs to, plus the zone it was recorded in.
    completed_on DATE NOT NULL,
    timezone     TEXT NOT NULL DEFAULT 'UTC',
    amount       INTEGER NOT NULL CHECK (amount BETWEEN 1 AND 100000),
    note         TEXT CHECK (note IS NULL OR char_length(note) <= 280),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at   TIMESTAMPTZ,
    server_seq   BIGINT NOT NULL DEFAULT nextval('sync_global_seq')
);

CREATE INDEX idx_habit_completions_habit_day
    ON habit_completions (habit_id, completed_on)
    WHERE deleted_at IS NULL;
CREATE INDEX idx_habit_completions_workspace_seq
    ON habit_completions (workspace_id, server_seq);
CREATE INDEX idx_habit_completions_owner_seq
    ON habit_completions (user_id, server_seq);

CREATE TABLE habit_reminders (
    habit_id   UUID PRIMARY KEY REFERENCES habits(id) ON DELETE CASCADE,
    hour       SMALLINT NOT NULL CHECK (hour BETWEEN 0 AND 23),
    minute     SMALLINT NOT NULL CHECK (minute BETWEEN 0 AND 59),
    days       SMALLINT[],
    enabled    BOOLEAN NOT NULL DEFAULT true,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    server_seq BIGINT NOT NULL DEFAULT nextval('sync_global_seq')
);

-- Copy the first version (habit tasks and their entries) so nothing is lost.
INSERT INTO habits (
    id, workspace_id, owner_user_id, name, description, kind, unit, target, starts_on
)
SELECT id, workspace_id, created_by_user_id, title, notes, habit_kind, habit_unit,
       habit_target, created_at::date
FROM tasks
WHERE is_habit;

INSERT INTO habit_completions (
    id, habit_id, workspace_id, user_id, completed_on, amount, created_at, updated_at,
    deleted_at, server_seq
)
SELECT id, task_id, workspace_id, created_by_user_id, entry_date, amount, created_at,
       updated_at, deleted_at, server_seq
FROM habit_entries;

ALTER TABLE sync_operation_ledger
    DROP CONSTRAINT sync_operation_ledger_entity_type_check;

ALTER TABLE sync_operation_ledger
    ADD CONSTRAINT sync_operation_ledger_entity_type_check
    CHECK (entity_type IN (
        'workspace', 'task', 'list', 'list_item', 'label', 'habit_entry',
        'habit', 'habit_category', 'habit_completion', 'habit_reminder'
    ));
