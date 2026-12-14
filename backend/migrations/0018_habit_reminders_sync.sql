-- ADR-0009: the reminder belongs to the habit and now travels with it.
ALTER TABLE habit_reminders ADD COLUMN deleted_at TIMESTAMPTZ;

CREATE INDEX idx_habit_reminders_server_seq ON habit_reminders (server_seq);
