-- When does "today" start for this user (night shifts).
ALTER TABLE user_preferences
    ADD COLUMN day_start_hour INTEGER NOT NULL DEFAULT 0
        CHECK (day_start_hour BETWEEN 0 AND 23);
