-- One level of subtasks: a task may point at a parent task in the same workspace.
ALTER TABLE tasks
    ADD COLUMN parent_task_id UUID REFERENCES tasks(id) ON DELETE CASCADE;

ALTER TABLE tasks
    ADD CONSTRAINT tasks_not_own_parent CHECK (parent_task_id IS NULL OR parent_task_id <> id);

CREATE INDEX idx_tasks_parent ON tasks (parent_task_id)
    WHERE parent_task_id IS NOT NULL AND deleted_at IS NULL;
