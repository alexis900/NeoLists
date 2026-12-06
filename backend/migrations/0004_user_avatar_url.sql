-- Profile image URL provided by an external identity provider (NeoID `picture`).
-- Null for local accounts and for users who have not uploaded an image.

ALTER TABLE users
    ADD COLUMN avatar_url TEXT
    CHECK (avatar_url IS NULL OR char_length(avatar_url) BETWEEN 8 AND 512);
