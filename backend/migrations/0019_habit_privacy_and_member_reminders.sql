-- Per-member reminders and owner-only habits inside shared spaces.

-- Existing reminders belong to the habit's owner.
ALTER TABLE habit_reminders ADD COLUMN user_id UUID REFERENCES users(id) ON DELETE CASCADE;
UPDATE habit_reminders r
SET user_id = h.owner_user_id
FROM habits h
WHERE h.id = r.habit_id;
ALTER TABLE habit_reminders ALTER COLUMN user_id SET NOT NULL;
ALTER TABLE habit_reminders DROP CONSTRAINT habit_reminders_pkey;
ALTER TABLE habit_reminders ADD PRIMARY KEY (habit_id, user_id);
CREATE INDEX idx_habit_reminders_user_seq ON habit_reminders (user_id, server_seq);

ALTER TABLE habits
    ADD COLUMN visibility TEXT NOT NULL DEFAULT 'shared'
    CHECK (visibility IN ('shared', 'private'));
