-- Display preferences: time format, date format and app language.
ALTER TABLE user_preferences
    ADD COLUMN time_format TEXT NOT NULL DEFAULT '24h'
        CHECK (time_format IN ('24h', '12h')),
    ADD COLUMN date_format TEXT NOT NULL DEFAULT 'dmy'
        CHECK (date_format IN ('dmy', 'mdy')),
    ADD COLUMN language TEXT NOT NULL DEFAULT 'system'
        CHECK (language IN ('system', 'es', 'en'));
