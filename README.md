# Roomly

Roomly is a synchronized watch-party platform. The repository is being built as a Rust modular backend and a native Android client.

## Current implementation status

The repository was empty at the start of development. The first implementation milestone establishes the Rust API, local infrastructure, database schema, Android Compose shell, and CI. Features are marked complete only after implementation and tests exist.

## Architecture

- `backend/` — Rust, Axum, Tokio, SQLx, PostgreSQL, Redis and WebSocket API.
- `android/` — Kotlin, Jetpack Compose and Material 3 client.
- `deploy/` — container and operational configuration.
- `docs/` — architecture and API decisions.

## Local development

Copy `.env.example` to `.env`, then run:

```bash
docker compose up --build
```

The API health endpoint is `http://localhost:8080/api/v1/health`.

## Video providers

Roomly coordinates playback controls and metadata; it does not proxy or store third-party video. Provider adapters must use official, permitted embed/player APIs. Provider capabilities determine whether playback can be controlled or only loosely coordinated.

## Security

Never commit `.env`, signing keys, tokens, or production credentials. See `docs/architecture.md` for the current design and limitations.
