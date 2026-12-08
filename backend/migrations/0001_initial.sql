CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE TABLE users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email TEXT NOT NULL UNIQUE,
    username TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    display_name TEXT NOT NULL,
    avatar_url TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE rooms (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL REFERENCES users(id),
    name TEXT NOT NULL,
    visibility TEXT NOT NULL DEFAULT 'private' CHECK (visibility IN ('public', 'private', 'invite')),
    provider TEXT NOT NULL,
    video_id TEXT NOT NULL,
    playback_state TEXT NOT NULL DEFAULT 'paused' CHECK (playback_state IN ('playing', 'paused')),
    position_ms BIGINT NOT NULL DEFAULT 0 CHECK (position_ms >= 0),
    playback_rate REAL NOT NULL DEFAULT 1.0 CHECK (playback_rate BETWEEN 0.25 AND 4.0),
    revision BIGINT NOT NULL DEFAULT 0,
    max_participants INTEGER NOT NULL DEFAULT 8 CHECK (max_participants BETWEEN 2 AND 100),
    locked BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE room_members (
    room_id UUID NOT NULL REFERENCES rooms(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role TEXT NOT NULL DEFAULT 'member' CHECK (role IN ('owner', 'moderator', 'member')),
    joined_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (room_id, user_id)
);
CREATE TABLE room_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    room_id UUID NOT NULL,
    user_id UUID NOT NULL REFERENCES users(id),
    provider TEXT NOT NULL,
    video_id TEXT NOT NULL,
    watched_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX rooms_public_created_idx ON rooms (created_at DESC) WHERE visibility = 'public';
CREATE INDEX room_members_user_idx ON room_members (user_id);
CREATE INDEX room_history_user_watched_idx ON room_history (user_id, watched_at DESC);
