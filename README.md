# Roomly

Roomly is an Android watch-party app with a Rust API. The current runnable slice supports accounts, public rooms, YouTube embeds, and server-broadcast playback controls.

## Run the backend locally

1. Copy the environment template and generate a real JWT secret:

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

4. Verify the API:

   ```bash
   curl http://localhost:8080/api/v1/health
   ```

The API applies SQL migrations automatically at startup. PostgreSQL and Redis data are stored in named Docker volumes.

## Run Android

Open `android/` in Android Studio and run the `app` configuration, or use the GitHub Actions `roomly-debug-apk` artifact after a successful CI run.

- Android emulator: use `http://10.0.2.2:8080` as the API URL.
- Physical device on the same LAN: use `http://<computer-LAN-IP>:8080`.
- Hosted server: use an HTTPS API URL.

The API URL can be changed on the sign-in screen. Debug builds allow local HTTP; release builds do not.

## First two-device test

1. Register an account on each device.
2. On device one, create a public room with provider `youtube` and a YouTube video ID or URL.
3. Copy the room UUID shown in the room list.
4. On device two, enter that UUID under **Join public room**.
5. Open the room on both devices and use Roomly's Play, Pause, and +10 seconds controls.

## Current limitations

YouTube is the only embedded player. Playback commands and the latest room state are persisted in PostgreSQL and broadcast between connected clients handled by the same API process. Redis Pub/Sub, multi-instance fan-out, player-originated state reporting, provider adapters for VK and other platforms, invitations, chat, voice, and release signing are not yet implemented.

Do not expose a debug HTTP deployment to the public internet. Use HTTPS, a strong secret, and a hardened production configuration before public use.
