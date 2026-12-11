-- ADR-0009: habits are their own entities, so the task-based model goes away.
-- The new tables and the copy of the old rows were added in 0016.
DROP TABLE IF EXISTS habit_entries;

ALTER TABLE tasks
    DROP COLUMN IF EXISTS is_habit,
    DROP COLUMN IF EXISTS habit_kind,
    DROP COLUMN IF EXISTS habit_target,
    DROP COLUMN IF EXISTS habit_unit;
