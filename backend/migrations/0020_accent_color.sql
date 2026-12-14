-- Personal accent colour for the app, chosen by each user.
ALTER TABLE user_preferences
    ADD COLUMN accent_color TEXT NOT NULL DEFAULT 'coral'
        CHECK (accent_color IN (
            'coral', 'emerald', 'blue', 'indigo', 'violet', 'amber', 'rose', 'teal'
        ));
