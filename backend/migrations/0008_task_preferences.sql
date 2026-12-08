-- Syncable task preferences. Device-local settings (biometric lock) stay out.
ALTER TABLE user_preferences
    ADD COLUMN default_due_hour INTEGER NOT NULL DEFAULT 9
        CHECK (default_due_hour BETWEEN 0 AND 23),
    ADD COLUMN week_start TEXT NOT NULL DEFAULT 'monday'
        CHECK (week_start IN ('monday', 'sunday')),
    ADD COLUMN default_task_view TEXT NOT NULL DEFAULT 'all'
        CHECK (default_task_view IN ('today', 'all', 'calendar'));
