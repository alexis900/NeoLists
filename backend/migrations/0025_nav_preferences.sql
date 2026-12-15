-- Per-user navigation bar preferences (synced with the account).
ALTER TABLE user_preferences
    ADD COLUMN nav_tab_order TEXT NOT NULL DEFAULT 'tasks,habits,lists,spaces'
        CHECK (char_length(nav_tab_order) BETWEEN 5 AND 40),
    ADD COLUMN hidden_nav_tabs TEXT NOT NULL DEFAULT ''
        CHECK (char_length(hidden_nav_tabs) <= 32),
    ADD COLUMN nav_task_badge BOOLEAN NOT NULL DEFAULT true;
