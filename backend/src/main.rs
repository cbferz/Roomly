use argon2::{
    password_hash::{PasswordHash, PasswordHasher, PasswordVerifier, SaltString},
    Argon2,
};
use axum::{
    extract::{ws::{Message, WebSocket, WebSocketUpgrade}, Path, State},
    http::{header::AUTHORIZATION, HeaderMap, StatusCode},
    response::IntoResponse,
    routing::{get, post},
    Json, Router,
};
use chrono::{DateTime, Duration, Utc};
use jsonwebtoken::{decode, encode, DecodingKey, EncodingKey, Header, Validation};
use serde::{Deserialize, Serialize};
use serde_json::json;
use sqlx::{postgres::PgPoolOptions, PgPool};
use std::{collections::HashMap, env, net::SocketAddr, sync::Arc};
use tokio::sync::{broadcast, RwLock};
use tower_http::{cors::CorsLayer, trace::TraceLayer};
use tracing::{info, warn};
use uuid::Uuid;
use reqwest::Client;

#[derive(Clone)]
struct AppState {
    db: PgPool,
    redis: redis::Client,
    jwt_secret: Arc<String>,
    rooms: Arc<RwLock<HashMap<Uuid, RoomRuntime>>>,
    turnstile_secret: Option<Arc<String>>,
    turnstile_verify_url: String,
    http: Client,
}
#[derive(Clone)]
struct RoomRuntime {
    state: PlaybackSnapshot,
    events: broadcast::Sender<RoomEvent>,
}
#[derive(Clone, Serialize, Deserialize)]
struct PlaybackSnapshot {
    room_id: Uuid,
    playback_state: String,
    position_ms: u64,
    playback_rate: f64,
    revision: u64,
    updated_at: DateTime<Utc>,
}
#[derive(Clone, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
enum ClientCommand {
    Play { position_ms: Option<u64>, command_id: Uuid },
    Pause { position_ms: Option<u64>, command_id: Uuid },
    Seek { position_ms: u64, command_id: Uuid },
}
#[derive(Clone, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
enum RoomEvent {
    Snapshot { snapshot: PlaybackSnapshot },
    PlaybackChanged { snapshot: PlaybackSnapshot, command_id: Uuid },
    Error { message: String },
}
#[derive(Clone, Serialize, Deserialize)]
struct Claims {
    sub: Uuid,
    exp: usize,
    iat: usize,
}
#[derive(Deserialize)]
struct RegisterRequest {
    email: String,
    username: String,
    password: String,
    display_name: Option<String>,
    captcha_token: String,
}
#[derive(Deserialize)]
struct LoginRequest {
    login: String,
    password: String,
}
#[derive(Serialize)]
struct UserDto {
    id: Uuid,
    email: String,
    username: String,
    display_name: String,
}
#[derive(Serialize)]
struct AuthResponse {
    access_token: String,
    token_type: &'static str,
    expires_in: u64,
    user: UserDto,
}
#[derive(Deserialize)]
struct CreateRoomRequest {
    name: String,
    visibility: Option<String>,
    provider: String,
    video_id: String,
    max_participants: Option<i32>,
}
#[derive(Serialize)]
struct RoomDto {
    id: Uuid,
    name: String,
    visibility: String,
    provider: String,
    video_id: String,
    playback_state: String,
    position_ms: i64,
    playback_rate: f32,
    revision: i64,
    max_participants: i32,
    owner_id: Uuid,
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    dotenvy::dotenv().ok();
    tracing_subscriber::fmt()
        .with_env_filter(tracing_subscriber::EnvFilter::try_from_default_env()
            .unwrap_or_else(|_| "roomly=info,tower_http=info".into()))
        .init();

    let database_url = env::var("DATABASE_URL")?;
    let redis_url = env::var("REDIS_URL")?;
    let jwt_secret = env::var("JWT_SECRET")?;
    if jwt_secret.len() < 32 {
        return Err("JWT_SECRET must contain at least 32 characters".into());
    }
    let db = PgPoolOptions::new().max_connections(20).connect(&database_url).await?;
    let redis = redis::Client::open(redis_url)?;
    let turnstile_secret = env::var("TURNSTILE_SECRET_KEY").ok()
        .filter(|value| !value.trim().is_empty()).map(Arc::new);
    if turnstile_secret.is_none() { warn!("TURNSTILE_SECRET_KEY is not configured; registration is disabled"); }
    let turnstile_verify_url = env::var("TURNSTILE_VERIFY_URL")
        .unwrap_or_else(|_| "https://challenges.cloudflare.com/turnstile/v0/siteverify".into());
    let http = Client::builder().timeout(std::time::Duration::from_secs(8)).build()?;    sqlx::migrate::Migrator::new(std::path::Path::new("./migrations")).await?.run(&db).await?;

    let state = AppState {
        db, redis, jwt_secret: Arc::new(jwt_secret),
        rooms: Arc::new(RwLock::new(HashMap::new())), turnstile_secret, turnstile_verify_url, http,
    };
    let app = Router::new()
        .route("/api/v1/health", get(health))
        .route("/api/v1/auth/register", post(register))
        .route("/api/v1/auth/login", post(login))
        .route("/api/v1/auth/me", get(me))
        .route("/api/v1/rooms", get(list_rooms).post(create_room))
        .route("/api/v1/rooms/:room_id", get(get_room))
        .route("/api/v1/rooms/:room_id/join", post(join_room))
        .route("/ws/rooms/:room_id", get(room_socket))
        .with_state(state)
        .layer(CorsLayer::permissive())
        .layer(TraceLayer::new_for_http());

    let host = env::var("ROOMLY_HOST").unwrap_or_else(|_| "0.0.0.0".into());
    let port: u16 = env::var("ROOMLY_PORT").unwrap_or_else(|_| "8080".into()).parse()?;
    let addr: SocketAddr = format!("{host}:{port}").parse()?;
    let listener = tokio::net::TcpListener::bind(addr).await?;
    info!(%addr, "Roomly API listening");
    axum::serve(listener, app).await?;
    Ok(())
}

async fn health(State(state): State<AppState>) -> impl IntoResponse {
    let db_ok = sqlx::query("SELECT 1").execute(&state.db).await.is_ok();
    let redis_ok = match state.redis.get_multiplexed_async_connection().await {
        Ok(mut conn) => redis::cmd("PING").query_async::<String>(&mut conn).await.is_ok(),
        Err(_) => false,
    };
    let healthy = db_ok && redis_ok;
    (if healthy { StatusCode::OK } else { StatusCode::SERVICE_UNAVAILABLE },
     Json(json!({"ok": healthy, "service":"roomly-api",
        "dependencies":{"postgres":db_ok,"redis":redis_ok}})))
}

fn bearer(headers: &HeaderMap, secret: &str) -> Result<Claims, StatusCode> {
    let raw = headers.get(AUTHORIZATION).and_then(|v| v.to_str().ok()).ok_or(StatusCode::UNAUTHORIZED)?;
    let token = raw.strip_prefix("Bearer ").ok_or(StatusCode::UNAUTHORIZED)?;
    decode::<Claims>(token, &DecodingKey::from_secret(secret.as_bytes()), &Validation::default())
        .map(|data| data.claims).map_err(|_| StatusCode::UNAUTHORIZED)
}
fn issue_token(user_id: Uuid, secret: &str) -> Result<String, StatusCode> {
    let now = Utc::now();
    let claims = Claims {
        sub: user_id,
        iat: now.timestamp() as usize,
        exp: (now + Duration::days(7)).timestamp() as usize,
    };
    encode(&Header::default(), &claims, &EncodingKey::from_secret(secret.as_bytes()))
        .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)
}
fn valid_identity(email: &str, username: &str, password: &str) -> bool {
    email.len() <= 254 && email.contains('@') && email.rsplit('@').next().is_some_and(|d| d.contains('.'))
        && username.len() >= 3 && username.len() <= 32
        && username.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_' || c == b'.')
        && password.len() >= 10 && password.len() <= 128
}
#[derive(Deserialize)]
struct TurnstileResponse { success: bool }

async fn verify_turnstile(state: &AppState, token: &str) -> Result<(), StatusCode> {
    let secret = state.turnstile_secret.as_deref().ok_or(StatusCode::SERVICE_UNAVAILABLE)?;
    if token.trim().is_empty() { return Err(StatusCode::BAD_REQUEST); }
    let response = state.http.post(&state.turnstile_verify_url)
        .form(&[("secret", secret.as_str()), ("response", token)])
        .send().await.map_err(|_| StatusCode::BAD_GATEWAY)?;
    let result = response.json::<TurnstileResponse>().await.map_err(|_| StatusCode::BAD_GATEWAY)?;
    if result.success { Ok(()) } else { Err(StatusCode::FORBIDDEN) }
}
async fn register(State(state): State<AppState>, Json(body): Json<RegisterRequest>)
    -> Result<(StatusCode, Json<AuthResponse>), StatusCode> {
    let email = body.email.trim().to_ascii_lowercase();
    let username = body.username.trim().to_ascii_lowercase();
    if !valid_identity(&email, &username, &body.password) { return Err(StatusCode::BAD_REQUEST); }
    let display_name = body.display_name.unwrap_or_else(|| username.clone()).trim().to_string();
    if display_name.is_empty() || display_name.len() > 64 { return Err(StatusCode::BAD_REQUEST); }
    verify_turnstile(&state, &body.captcha_token).await?;
    let salt = SaltString::generate(&mut argon2::password_hash::rand_core::OsRng);
    let password_hash = Argon2::default().hash_password(body.password.as_bytes(), &salt)
        .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?.to_string();
    let user = sqlx::query_as::<_, (Uuid,String,String,String)>(
        "INSERT INTO users (email,username,password_hash,display_name) VALUES ($1,$2,$3,$4) RETURNING id,email,username,display_name"
    ).bind(&email).bind(&username).bind(password_hash).bind(&display_name)
      .fetch_one(&state.db).await.map_err(|e| {
          if e.to_string().contains("unique") { StatusCode::CONFLICT } else { StatusCode::INTERNAL_SERVER_ERROR }
      })?;
    let token = issue_token(user.0, &state.jwt_secret)?;
    Ok((StatusCode::CREATED, Json(AuthResponse { access_token: token, token_type: "Bearer", expires_in: 604800,
        user: UserDto { id:user.0,email:user.1,username:user.2,display_name:user.3 } })))
}
async fn login(State(state): State<AppState>, Json(body): Json<LoginRequest>)
    -> Result<Json<AuthResponse>, StatusCode> {
    let login = body.login.trim().to_ascii_lowercase();
    let row = sqlx::query_as::<_, (Uuid, String, String, String, String)>(
        "SELECT id,email,username,display_name,password_hash FROM users WHERE lower(email)=$1 OR lower(username)=$1"
    ).bind(login).fetch_optional(&state.db).await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?
     .ok_or(StatusCode::UNAUTHORIZED)?;
    let parsed = PasswordHash::new(&row.4).map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    Argon2::default().verify_password(body.password.as_bytes(), &parsed)
        .map_err(|_| StatusCode::UNAUTHORIZED)?;
    let token = issue_token(row.0, &state.jwt_secret)?;
    Ok(Json(AuthResponse { access_token: token, token_type: "Bearer", expires_in: 604800,
        user: UserDto { id: row.0, email: row.1, username: row.2, display_name: row.3 } }))
}
async fn me(State(state): State<AppState>, headers: HeaderMap) -> Result<Json<UserDto>, StatusCode> {
    let claims = bearer(&headers, &state.jwt_secret)?;
    let row = sqlx::query_as::<_, (Uuid, String, String, String)>(
        "SELECT id,email,username,display_name FROM users WHERE id=$1"
    ).bind(claims.sub).fetch_optional(&state.db).await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?
     .ok_or(StatusCode::UNAUTHORIZED)?;
    Ok(Json(UserDto { id: row.0, email: row.1, username: row.2, display_name: row.3 }))
}
async fn create_room(State(state): State<AppState>, headers: HeaderMap, Json(body): Json<CreateRoomRequest>)
    -> Result<(StatusCode, Json<RoomDto>), StatusCode> {
    let claims = bearer(&headers, &state.jwt_secret)?;
    let name = body.name.trim();
    let provider = body.provider.trim().to_ascii_lowercase();
    let video_id = body.video_id.trim();
    let visibility = body.visibility.unwrap_or_else(|| "private".into());
    let max = body.max_participants.unwrap_or(8);
    if name.is_empty() || name.len() > 80 || provider.is_empty() || provider.len() > 32
        || video_id.is_empty() || video_id.len() > 256 || !["public","private","invite"].contains(&visibility.as_str())
        || !(2..=100).contains(&max) { return Err(StatusCode::BAD_REQUEST); }
    let mut tx = state.db.begin().await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    let room = sqlx::query_as::<_, (Uuid,String,String,String,String,String,i64,f32,i64,i32,Uuid)>(
        "INSERT INTO rooms (owner_id,name,visibility,provider,video_id,max_participants) VALUES ($1,$2,$3,$4,$5,$6) RETURNING id,name,visibility,provider,video_id,playback_state,position_ms,playback_rate,revision,max_participants,owner_id"
    ).bind(claims.sub).bind(name).bind(&visibility).bind(&provider).bind(video_id).bind(max)
     .fetch_one(&mut *tx).await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    sqlx::query("INSERT INTO room_members (room_id,user_id,role) VALUES ($1,$2,'owner')")
        .bind(room.0).bind(claims.sub).execute(&mut *tx).await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    tx.commit().await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    Ok((StatusCode::CREATED, Json(room_dto(room))))
}
fn room_dto(r:(Uuid,String,String,String,String,String,i64,f32,i64,i32,Uuid))->RoomDto {
    RoomDto { id:r.0,name:r.1,visibility:r.2,provider:r.3,video_id:r.4,playback_state:r.5,
        position_ms:r.6,playback_rate:r.7,revision:r.8,max_participants:r.9,owner_id:r.10 }
}
async fn list_rooms(State(state): State<AppState>, headers: HeaderMap) -> Result<Json<Vec<RoomDto>>, StatusCode> {
    let claims = bearer(&headers, &state.jwt_secret)?;
    let rows = sqlx::query_as::<_, (Uuid,String,String,String,String,String,i64,f32,i64,i32,Uuid)>(
        "SELECT r.id,r.name,r.visibility,r.provider,r.video_id,r.playback_state,r.position_ms,r.playback_rate,r.revision,r.max_participants,r.owner_id FROM rooms r JOIN room_members m ON m.room_id=r.id WHERE m.user_id=$1 ORDER BY r.updated_at DESC"
    ).bind(claims.sub).fetch_all(&state.db).await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    Ok(Json(rows.into_iter().map(room_dto).collect()))
}
async fn get_room(State(state): State<AppState>, headers: HeaderMap, Path(room_id): Path<Uuid>)
    -> Result<Json<RoomDto>, StatusCode> {
    let claims = bearer(&headers, &state.jwt_secret)?;
    let row = sqlx::query_as::<_, (Uuid,String,String,String,String,String,i64,f32,i64,i32,Uuid)>(
        "SELECT r.id,r.name,r.visibility,r.provider,r.video_id,r.playback_state,r.position_ms,r.playback_rate,r.revision,r.max_participants,r.owner_id FROM rooms r JOIN room_members m ON m.room_id=r.id WHERE r.id=$1 AND m.user_id=$2"
    ).bind(room_id).bind(claims.sub).fetch_optional(&state.db).await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?
     .ok_or(StatusCode::NOT_FOUND)?;
    Ok(Json(room_dto(row)))
}
async fn join_room(State(state): State<AppState>, headers: HeaderMap, Path(room_id): Path<Uuid>)
    -> Result<StatusCode, StatusCode> {
    let claims = bearer(&headers, &state.jwt_secret)?;
    let mut tx = state.db.begin().await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    let room = sqlx::query_as::<_, (String,bool,i32)>(
        "SELECT visibility,locked,max_participants FROM rooms WHERE id=$1 FOR UPDATE"
    ).bind(room_id).fetch_optional(&mut *tx).await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?
     .ok_or(StatusCode::NOT_FOUND)?;
    if room.0 != "public" || room.1 { return Err(StatusCode::FORBIDDEN); }
    let exists: bool = sqlx::query_scalar("SELECT EXISTS(SELECT 1 FROM room_members WHERE room_id=$1 AND user_id=$2)")
        .bind(room_id).bind(claims.sub).fetch_one(&mut *tx).await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    if !exists {
        let count:i64=sqlx::query_scalar("SELECT count(*) FROM room_members WHERE room_id=$1")
            .bind(room_id).fetch_one(&mut *tx).await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
        if count >= room.2 as i64 { return Err(StatusCode::CONFLICT); }
        sqlx::query("INSERT INTO room_members(room_id,user_id,role) VALUES($1,$2,'member')")
            .bind(room_id).bind(claims.sub).execute(&mut *tx).await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    }
    tx.commit().await.map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    Ok(StatusCode::NO_CONTENT)
}

async fn room_socket(
    ws: WebSocketUpgrade, Path(room_id): Path<Uuid>, State(state): State<AppState>, headers: HeaderMap,
) -> impl IntoResponse {
    let Ok(claims) = bearer(&headers, &state.jwt_secret) else { return StatusCode::UNAUTHORIZED.into_response(); };
    let member: bool = sqlx::query_scalar("SELECT EXISTS(SELECT 1 FROM room_members WHERE room_id=$1 AND user_id=$2)")
        .bind(room_id).bind(claims.sub).fetch_one(&state.db).await.unwrap_or(false);
    if !member { return StatusCode::FORBIDDEN.into_response(); }
    ws.on_upgrade(move |socket| handle_room_socket(socket, room_id, state)).into_response()
}
async fn handle_room_socket(mut socket: WebSocket, room_id: Uuid, state: AppState) {
    let mut receiver = {
        let mut rooms = state.rooms.write().await;
        if let std::collections::hash_map::Entry::Vacant(entry) = rooms.entry(room_id) {
            let row = sqlx::query_as::<_, (String,i64,f32,i64,DateTime<Utc>)>(
                "SELECT playback_state,position_ms,playback_rate,revision,updated_at FROM rooms WHERE id=$1"
            ).bind(room_id).fetch_optional(&state.db).await.ok().flatten();
            let Some(row) = row else { return; };
            let (events, _) = broadcast::channel(128);
            entry.insert(RoomRuntime { state: PlaybackSnapshot {
                room_id, playback_state:row.0, position_ms:row.1.max(0) as u64,
                playback_rate:row.2 as f64, revision:row.3.max(0) as u64, updated_at:row.4,
            }, events });
        }
        let Some(runtime) = rooms.get(&room_id) else { return; };
        let receiver = runtime.events.subscribe();
        if let Ok(payload) = serde_json::to_string(&RoomEvent::Snapshot { snapshot: runtime.state.clone() }) {
            if socket.send(Message::Text(payload)).await.is_err() { return; }
        }
        receiver
    };
    loop {
        tokio::select! {
            incoming = socket.recv() => {
                let Some(Ok(message)) = incoming else { break; };
                if let Message::Text(text) = message {
                    match serde_json::from_str::<ClientCommand>(text.as_str()) {
                        Ok(command) => apply_command(room_id, command, &state).await,
                        Err(error) => {
                            warn!(%room_id, %error, "invalid room command");
                            let event = RoomEvent::Error { message:"Invalid command payload".into() };
                            if let Ok(payload)=serde_json::to_string(&event) {
                                if socket.send(Message::Text(payload)).await.is_err() { break; }
                            }
                        }
                    }
                }
            }
            event = receiver.recv() => {
                match event {
                    Ok(event) => if let Ok(payload)=serde_json::to_string(&event) {
                        if socket.send(Message::Text(payload)).await.is_err() { break; }
                    },
                    Err(broadcast::error::RecvError::Lagged(_)) => {
                        let snapshot=state.rooms.read().await.get(&room_id).map(|r|r.state.clone());
                        if let Some(snapshot)=snapshot {
                            if let Ok(payload)=serde_json::to_string(&RoomEvent::Snapshot{snapshot}) {
                                if socket.send(Message::Text(payload)).await.is_err() { break; }
                            }
                        }
                    },
                    Err(broadcast::error::RecvError::Closed)=>break,
                }
            }
        }
    }
}
async fn apply_command(room_id: Uuid, command: ClientCommand, state: &AppState) {
    let mut rooms = state.rooms.write().await;
    let Some(runtime) = rooms.get(&room_id) else { return; };
    let mut next = runtime.state.clone();
    let sender = runtime.events.clone();
    let command_id = match command {
        ClientCommand::Play { position_ms, command_id } => {
            if let Some(position) = position_ms { next.position_ms = position; }
            next.playback_state = "playing".into();
            command_id
        }
        ClientCommand::Pause { position_ms, command_id } => {
            if let Some(position) = position_ms { next.position_ms = position; }
            next.playback_state = "paused".into();
            command_id
        }
        ClientCommand::Seek { position_ms, command_id } => {
            next.position_ms = position_ms;
            command_id
        }
    };
    let position = next.position_ms.min(i64::MAX as u64) as i64;
    let persisted = sqlx::query_as::<_, (i64, DateTime<Utc>)>(
        "UPDATE rooms SET playback_state=$2,position_ms=$3,revision=revision+1,updated_at=now() WHERE id=$1 RETURNING revision,updated_at"
    )
    .bind(room_id)
    .bind(&next.playback_state)
    .bind(position)
    .fetch_optional(&state.db)
    .await
    .ok()
    .flatten();
    let Some((revision, updated_at)) = persisted else { return; };
    next.revision = revision.max(0) as u64;
    next.updated_at = updated_at;
    if let Some(runtime) = rooms.get_mut(&room_id) {
        runtime.state = next.clone();
    }
    drop(rooms);
    let _ = sender.send(RoomEvent::PlaybackChanged { snapshot: next, command_id });
}
