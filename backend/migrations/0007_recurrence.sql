-- Optional recurrence rule for tasks. NULL means the task does not repeat.
ALTER TABLE tasks
    ADD COLUMN recurrence TEXT
    CHECK (
        recurrence IS NULL
        OR recurrence IN ('daily', 'weekdays', 'weekly', 'monthly', 'yearly')
    );
