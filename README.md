# Roomly

Roomly is an Android watch-party app with a Rust API.

## Production API

The Android app is configured to use:

`https://film.tendercheck.pro:8083`

The API endpoint is fixed in the app build; users do not need to enter or change an API address during sign-in or registration.

## Run the backend

1. Copy the environment template and generate a strong JWT secret:

   ```bash
   cp .env.example .env
   openssl rand -hex 32
   ```

2. Put the generated value into `JWT_SECRET` in `.env`.
3. Start the API and dependencies:

   ```bash
   docker compose up --build -d
   docker compose logs -f backend
   ```

4. Verify the API from the server:

   ```bash
   curl http://127.0.0.1:8083/api/v1/health
   ```

Docker maps host port `8083` to the API's internal port `8080`. The app expects HTTPS on `film.tendercheck.pro:8083`; configure a TLS reverse proxy on that public endpoint and proxy requests to `http://127.0.0.1:8083` (or change the container binding to a private upstream port if the proxy shares the host). Do not expose the plain HTTP upstream directly to the public internet.

PostgreSQL and Redis data are stored in named Docker volumes. SQL migrations are applied automatically at API startup.

## Current functionality and limitations

The current client supports account registration/login, public watch rooms, membership, WebSocket playback synchronization, and the YouTube embed player. YouTube is the only embedded provider. VK and other official player adapters, chat, invitations, voice/WebRTC, Redis Pub/Sub fan-out across multiple API replicas, and production deployment automation are not yet implemented.

Use HTTPS with a valid certificate for the public API endpoint. Never deploy with the example JWT secret.
