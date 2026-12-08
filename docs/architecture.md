# Roomly architecture

## Current baseline

Roomly starts as a modular monolith. The backend is Rust/Axum on Tokio; PostgreSQL is the durable source of truth and Redis is intended for ephemeral coordination, rate limiting, and distributed presence. Android is Kotlin + Compose.

## Playback authority

A room has one authoritative server revision. Clients submit commands with unique command IDs; the server serializes state transitions and broadcasts snapshots. Clients should estimate playback position from the last server snapshot and local monotonic elapsed time, then correct drift with provider-supported seeks. Never assume every provider exposes programmatic controls.

The first backend milestone currently contains an in-memory WebSocket playback runtime. It is process-local and is not yet durable or multi-instance safe. The next milestone must persist room state and use Redis Pub/Sub or Streams for cross-instance fan-out before production use.

## Video provider boundary

Each provider adapter owns URL parsing, canonical video identifiers, embed configuration, and a capability descriptor describing whether play, pause, seek, and rate changes are supported. Use official player SDKs and permitted embeds only. For providers without controllable embeds, expose synchronized start/seek guidance only where allowed; never bypass DRM, login walls, regional restrictions, or platform terms.

## Security and production gates

The initial WebSocket route is a transport skeleton, not a production authorization boundary. Before public deployment it must require authenticated membership, enforce owner/moderator permissions, validate origin and message size, rate-limit commands, and persist idempotency keys. JWT issuance, Argon2id password handling, invitations, chat, and voice SFU integration are subsequent implementation milestones.

Never commit production secrets. Use a high-entropy JWT secret from a secret manager in production. Rotate credentials if they are exposed.
