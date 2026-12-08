# Roomly architecture

## Runtime

Roomly is a modular monolith: Rust/Axum on Tokio, PostgreSQL as the durable source of truth, Redis reserved for coordination/rate limiting/presence, and a Kotlin + Jetpack Compose Android client.

The API runs SQLx migrations at startup. Configure `DATABASE_URL`, `REDIS_URL`, and a random `JWT_SECRET` of at least 32 characters. Do not use the example secret in a public deployment.

## Identity and rooms

- Registration stores Argon2id password hashes; login issues a seven-day JWT.
- Protected HTTP endpoints accept `Authorization: Bearer <token>`.
- A room is created with an owner membership row in the same PostgreSQL transaction.
- Public join checks visibility, lock state, and the participant cap.
- Room details and WebSocket connections are limited to current members.

## Playback authority

PostgreSQL stores the latest playback state and revision. The WebSocket handler loads the persisted snapshot when a room is first activated in a process, serializes local commands, persists each state transition, and broadcasts revisioned snapshots to connected clients on that process.

The current implementation is single-instance only: in-memory broadcast channels do not fan out across multiple API replicas. Redis Pub/Sub/Streams, durable command-idempotency keys, bounded message sizes, rate limiting, and drift correction are required before horizontal scaling or public production use.

## Video provider boundary

The Android app currently embeds YouTube using its official iframe player and applies server snapshots through the YouTube player messaging interface. Roomly control buttons are the authoritative play/pause/seek controls. Provider-originated state reporting is not yet implemented.

Each additional provider adapter must own URL parsing, canonical video identifiers, embed configuration, and a capability descriptor describing whether play, pause, seek, and rate changes are supported. Use official player SDKs and permitted embeds only. Never bypass DRM, login walls, regional restrictions, or platform terms.

## Production security gates

Use HTTPS and disable Android cleartext traffic in release builds. Configure restrictive CORS/origin policy, rate-limit registration/login and playback commands, validate WebSocket message size and schema, add command idempotency, and enforce owner/moderator permissions before public deployment. Never commit production secrets; use a secret manager and rotate exposed credentials.
