-- Compaction of sync tombstones.
--
-- Deleted rows stay as tombstones so other devices can see the deletion. After
-- the retention window they are purged, and the highest purged `server_seq`
-- becomes a floor: a client that has not pulled past it can no longer receive a
-- gap-free delta and has to resynchronise from scratch.

CREATE TABLE sync_compaction (
    id                   SMALLINT PRIMARY KEY CHECK (id = 1),
    compacted_server_seq BIGINT NOT NULL DEFAULT 0,
    compacted_at         TIMESTAMPTZ
);

INSERT INTO sync_compaction (id) VALUES (1);
