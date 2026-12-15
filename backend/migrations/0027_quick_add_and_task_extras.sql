-- Configurable "quick add" action layout (per user) and extra task fields.
ALTER TABLE user_preferences
    ADD COLUMN quick_add_actions TEXT NOT NULL DEFAULT
        'space:1,assignee:0,priority:0,date:1,reminder:0,labels:1,deadline:0,location:0,attachment:0'
        CHECK (char_length(quick_add_actions) BETWEEN 20 AND 300);

ALTER TABLE tasks
    ADD COLUMN deadline_at TIMESTAMPTZ,
    ADD COLUMN reminder_at TIMESTAMPTZ,
    ADD COLUMN location_name TEXT
        CHECK (location_name IS NULL OR char_length(location_name) <= 200),
    ADD COLUMN attachment_url TEXT
        CHECK (attachment_url IS NULL OR char_length(attachment_url) <= 2048);
