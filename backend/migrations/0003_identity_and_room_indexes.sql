-- Enforce case-insensitive identity uniqueness at the database boundary.
CREATE UNIQUE INDEX users_email_lower_unique ON users (lower(email));
CREATE UNIQUE INDEX users_username_lower_unique ON users (lower(username));

CREATE INDEX rooms_owner_updated_idx ON rooms (owner_id, updated_at DESC);
CREATE INDEX room_members_room_joined_idx ON room_members (room_id, joined_at ASC);
