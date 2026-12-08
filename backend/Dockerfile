FROM rust:1.83-bookworm AS builder
WORKDIR /app
COPY Cargo.toml ./
COPY src ./src
COPY migrations ./migrations
RUN cargo build --release
FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=builder /app/target/release/roomly /usr/local/bin/roomly
COPY --from=builder /app/migrations /app/migrations
ENV ROOMLY_HOST=0.0.0.0 ROOMLY_PORT=8080
EXPOSE 8080
USER 10001:10001
ENTRYPOINT ["roomly"]
