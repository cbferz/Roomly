# Roomly

Roomly is an Android watch-party app with a Rust API.

## Production API

The Android app is configured to use:

`https://film.tendercheck.pro:8086`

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
   curl http://127.0.0.1:18086/api/v1/health
   ```

Docker exposes the API only on `127.0.0.1:18086` and forwards it to the container port `8080`. Configure the TLS reverse proxy to listen publicly on `film.tendercheck.pro:8086` and proxy HTTP requests to `http://127.0.0.1:18086`. The Android app connects over HTTPS to the public endpoint. Do not expose the plain HTTP upstream directly to the internet.

PostgreSQL and Redis data are stored in named Docker volumes. SQL migrations are applied automatically at API startup.

## Current functionality and limitations

The current client supports account registration/login, public watch rooms, membership, WebSocket playback synchronization, and the YouTube embed player. YouTube is the only embedded provider. VK and other official player adapters, chat, invitations, voice/WebRTC, Redis Pub/Sub fan-out across multiple API replicas, and production deployment automation are not yet implemented.

Use HTTPS with a valid certificate for the public API endpoint. Never deploy with the example JWT secret.


## Email verification (SMTP)

New registrations are verified with a six-digit email code before a Roomly account is created.

1. Copy `.env.example` to `.env` on the server.
2. Set a strong unique `JWT_SECRET`, database credentials, and the mailbox password for `film@tendercheck.pro`.
3. Configure `SMTP_HOST=mail.tendercheck.pro`, `SMTP_PORT=587`, `SMTP_USERNAME=film@tendercheck.pro`, `SMTP_FROM=film@tendercheck.pro`, and `SMTP_STARTTLS=true`.
4. Keep the real `.env` out of Git. Do not paste SMTP credentials into issues or chat.
5. Rebuild and restart the backend so the new migration and SMTP settings are loaded.

The API sends a six-digit code that expires after 10 minutes. A code can be resent after 60 seconds; five incorrect attempts invalidate the current verification attempt. Registration endpoints remain unavailable until SMTP credentials are configured.

Endpoints:
- `POST /api/v1/auth/register` — request a code; body: `email`, `username`, `password`, optional `display_name`.
- `POST /api/v1/auth/verify-email` — confirm the code; body: `email`, `code`.
- `POST /api/v1/auth/resend-code` — resend; body: `email`.
