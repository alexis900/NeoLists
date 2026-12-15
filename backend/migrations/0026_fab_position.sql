-- Per-user position of the dynamic add button in the navigation bar.
ALTER TABLE user_preferences
    ADD COLUMN fab_position TEXT NOT NULL DEFAULT 'right'
        CHECK (fab_position IN ('left', 'center', 'right'));
