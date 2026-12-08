use axum::{
    extract::{ws::{Message, WebSocket, WebSocketUpgrade}, Path, State},
    http::StatusCode,
    response::IntoResponse,
    routing::get,
    Json, Router,
};
use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};
use sqlx::{postgres::PgPoolOptions, PgPool};
use std::{collections::HashMap, env, net::SocketAddr, sync::Arc};
use tokio::sync::{broadcast, RwLock};
use tower_http::trace::TraceLayer;
use tracing::{info, warn};
use uuid::Uuid;

#[derive(Clone)]
struct AppState {
    db: PgPool,
    redis: redis::Client,
    rooms: Arc<RwLock<HashMap<Uuid, RoomRuntime>>>,
}
#[derive(Clone)]
struct RoomRuntime {
    state: PlaybackSnapshot,
    events: broadcast::Sender<RoomEvent>,
}
#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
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

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    dotenvy::dotenv().ok();
    tracing_subscriber::fmt()
        .with_env_filter(tracing_subscriber::EnvFilter::try_from_default_env()
            .unwrap_or_else(|_| "roomly=info,tower_http=info".into()))
        .init();
    let database_url = env::var("DATABASE_URL")?;
    let redis_url = env::var("REDIS_URL")?;
    let db = PgPoolOptions::new().max_connections(20).connect_lazy(&database_url)?;
    let redis = redis::Client::open(redis_url)?;
    sqlx::migrate::Migrator::new(std::path::Path::new("./migrations")).await?.run(&db).await?;
    let state = AppState { db, redis, rooms: Arc::new(RwLock::new(HashMap::new())) };
    let app = Router::new()
        .route("/api/v1/health", get(health))
        .route("/ws/rooms/:room_id", get(room_socket))
        .with_state(state)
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
    let body = serde_json::json!({
        "ok": healthy, "service": "roomly-api",
        "dependencies": { "postgres": db_ok, "redis": redis_ok }
    });
    (if healthy { StatusCode::OK } else { StatusCode::SERVICE_UNAVAILABLE }, Json(body))
}

async fn room_socket(
    ws: WebSocketUpgrade,
    Path(room_id): Path<Uuid>,
    State(state): State<AppState>,
) -> impl IntoResponse {
    ws.on_upgrade(move |socket| handle_room_socket(socket, room_id, state))
}

async fn handle_room_socket(mut socket: WebSocket, room_id: Uuid, state: AppState) {
    let mut receiver = {
        let mut rooms = state.rooms.write().await;
        let runtime = rooms.entry(room_id).or_insert_with(|| {
            let (events, _) = broadcast::channel(128);
            RoomRuntime {
                state: PlaybackSnapshot {
                    room_id, playback_state: "paused".into(), position_ms: 0,
                    playback_rate: 1.0, revision: 0, updated_at: Utc::now(),
                },
                events,
            }
        });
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
                            let event = RoomEvent::Error { message: "Invalid command payload".into() };
                            if let Ok(payload) = serde_json::to_string(&event) {
                                if socket.send(Message::Text(payload)).await.is_err() { break; }
                            }
                        }
                    }
                }
            }
            event = receiver.recv() => {
                match event {
                    Ok(event) => {
                        if let Ok(payload) = serde_json::to_string(&event) {
                            if socket.send(Message::Text(payload)).await.is_err() { break; }
                        }
                    }
                    Err(broadcast::error::RecvError::Lagged(_)) => {
                        let snapshot = state.rooms.read().await.get(&room_id).map(|r| r.state.clone());
                        if let Some(snapshot) = snapshot {
                            if let Ok(payload) = serde_json::to_string(&RoomEvent::Snapshot { snapshot }) {
                                if socket.send(Message::Text(payload)).await.is_err() { break; }
                            }
                        }
                    }
                    Err(broadcast::error::RecvError::Closed) => break,
                }
            }
        }
    }
}

async fn apply_command(room_id: Uuid, command: ClientCommand, state: &AppState) {
    let (snapshot, command_id, sender) = {
        let mut rooms = state.rooms.write().await;
        let Some(runtime) = rooms.get_mut(&room_id) else { return; };
        let command_id = match command {
            ClientCommand::Play { position_ms, command_id } => {
                if let Some(position) = position_ms { runtime.state.position_ms = position; }
                runtime.state.playback_state = "playing".into();
                command_id
            }
            ClientCommand::Pause { position_ms, command_id } => {
                if let Some(position) = position_ms { runtime.state.position_ms = position; }
                runtime.state.playback_state = "paused".into();
                command_id
            }
            ClientCommand::Seek { position_ms, command_id } => {
                runtime.state.position_ms = position_ms;
                command_id
            }
        };
        runtime.state.revision += 1;
        runtime.state.updated_at = Utc::now();
        (runtime.state.clone(), command_id, runtime.events.clone())
    };
    let _ = sender.send(RoomEvent::PlaybackChanged { snapshot, command_id });
}
