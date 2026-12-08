# Implementation status

Last updated: 2026-12-08

## Repository baseline

The GitHub repository was empty at the start of work. The initial scaffold now exists on main.

## Implemented in the first bootstrap milestone

- Rust/Axum/Tokio service entry point.
- PostgreSQL connection pool and SQLx startup migrations.
- Initial users, rooms, membership, and viewing-history schema.
- Redis connectivity in the health endpoint.
- Process-local WebSocket playback state with revisioned snapshots and play/pause/seek commands.
- Docker Compose for API, PostgreSQL, and Redis.
- Kotlin/Compose Android application shell with a graphite discovery screen and collapsing bottom navigation.
- GitHub Actions workflow for Rust checks and Android debug APK artifact upload.

## Not implemented yet

- Registration/login, JWT issuance/verification, Argon2id.
- Authenticated room CRUD, membership enforcement, invitations, moderation and permissions.
- Durable playback state and Redis Pub/Sub fan-out.
- Provider adapters and embedded players.
- Chat, reactions, notifications, friends, profiles and history API.
- WebRTC voice/SFU.
- OpenAPI specification and automated integration tests.
- Original app icon export and launcher/adaptive resources.
- Release signing and release APK pipeline.

The current WebSocket route is deliberately development-only: it has no authentication and stores room state only in process memory. Do not expose it to the public internet until the security and persistence milestones are complete.
