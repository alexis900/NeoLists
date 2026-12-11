-- A habit is recorded at most once per day; correcting it is an update, not a
-- second entry.

CREATE UNIQUE INDEX idx_habit_entries_task_day_live
    ON habit_entries (task_id, entry_date)
    WHERE deleted_at IS NULL;
