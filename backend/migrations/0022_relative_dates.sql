-- Show today/tomorrow/yesterday instead of the numeric date where it applies.
ALTER TABLE user_preferences
    ADD COLUMN relative_dates BOOLEAN NOT NULL DEFAULT true;
