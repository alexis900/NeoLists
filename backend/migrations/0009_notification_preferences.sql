-- Notification preferences: quiet hours and sound/vibration.
ALTER TABLE user_preferences
    ADD COLUMN quiet_hours_enabled BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN quiet_hours_start INTEGER NOT NULL DEFAULT 23
        CHECK (quiet_hours_start BETWEEN 0 AND 23),
    ADD COLUMN quiet_hours_end INTEGER NOT NULL DEFAULT 8
        CHECK (quiet_hours_end BETWEEN 0 AND 23),
    ADD COLUMN notification_sound BOOLEAN NOT NULL DEFAULT true,
    ADD COLUMN notification_vibration BOOLEAN NOT NULL DEFAULT true;
