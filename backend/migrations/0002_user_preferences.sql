-- Syncable user preferences. Device-local settings (biometric lock) stay out.
CREATE TABLE user_preferences (
    user_id     UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    theme       TEXT NOT NULL DEFAULT 'system'
        CHECK (theme IN ('system', 'light', 'dark')),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
