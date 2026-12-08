# Roomly implementation status

Last updated: 2026-12-09

## Working vertical slice now present in main

### Backend
- Rust/Axum service starts against PostgreSQL and Redis.
- SQLx migrations create users, rooms, memberships, viewing history, and case-insensitive unique identity indexes.
- Registration and login endpoints hash passwords with Argon2id and issue seven-day JWT bearer tokens.
- `GET /api/v1/auth/me` validates the bearer token.
- Authenticated room creation and member-only room listing/details.
- Public-room join endpoint enforces the room participant limit and rejects locked/private rooms.
- WebSocket upgrade requires a valid bearer token and room membership.
- Playback snapshots are loaded from and written to PostgreSQL; play, pause, and seek revisions are broadcast to connected clients in one backend process.
- Health endpoint checks PostgreSQL and Redis.

### Android
- Kotlin/Compose client has real registration/login forms and configurable API base URL.
- Authenticated room list, public room creation, joining by room UUID, and room details.
- OkHttp WebSocket client sends playback commands and receives server snapshots.
- Official YouTube iframe embed is displayed for YouTube video IDs/URLs; synchronized play/pause/seek is driven by Roomly controls.

### Infrastructure
- Docker Compose defines API, PostgreSQL, and Redis.
- GitHub Actions checks Rust and builds a debug APK artifact when CI succeeds.

## Known limitations — not production complete

- YouTube is the only embedded player implemented. VK and other providers still need official embed/player adapters and provider-specific synchronization capability checks.
- YouTube playback control is currently driven by Roomly's controls; player-originated state changes are not yet reported back to the server.
- WebSocket fan-out and runtime snapshots are process-local. PostgreSQL is durable, but multiple API replicas are not coordinated through Redis Pub/Sub yet.
- Playback command idempotency, command replay protection, rate limits, WebSocket message-size limits, origin policy, and server-side owner/moderator permissions remain to be implemented.
- Public-room discovery, private invitations, membership removal, moderation, chat, reactions, notifications, friends, profiles, and history API are not implemented.
- Redis is currently used for health checks only.
- Voice/WebRTC SFU, OpenAPI, integration tests, release signing, and production deployment automation are not implemented.
- Android uses cleartext HTTP to support local development. Production builds must use HTTPS and disable cleartext traffic.
- Original app icon export and launcher/adaptive icon resources are still missing; preserve the user's `assets/app-icon/README.md` and add the supplied PNG at its documented path when available.

## Test status

Do not treat the application as build-verified until the current GitHub Actions run reports both Rust checks and Android debug APK build as successful. A green build is not a substitute for end-to-end testing against a deployed API and two Android devices.
