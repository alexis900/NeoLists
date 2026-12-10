FROM docker.io/library/rust:1.88-bookworm AS builder
WORKDIR /app
COPY Cargo.toml Cargo.lock ./
COPY crates ./crates
COPY migrations ./migrations
RUN cargo build --release --bin neolist-server --bin neolist-admin

FROM docker.io/library/debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates curl \
    && rm -rf /var/lib/apt/lists/*
COPY --from=builder /app/target/release/neolist-server /usr/local/bin/neolist-server
COPY --from=builder /app/target/release/neolist-admin /usr/local/bin/neolist-admin
EXPOSE 8080
ENV NEOLIST_BIND_ADDR=0.0.0.0:8080
CMD ["neolist-server"]
