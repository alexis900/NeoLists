-- The system accent follows the wallpaper theme on Android 12+.
ALTER TABLE user_preferences DROP CONSTRAINT user_preferences_accent_color_check;
ALTER TABLE user_preferences
    ADD CONSTRAINT user_preferences_accent_color_check
    CHECK (accent_color IN (
        'system', 'coral', 'emerald', 'blue', 'indigo', 'violet', 'amber', 'rose', 'teal'
    ));
