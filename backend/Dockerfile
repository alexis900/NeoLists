FROM docker.io/library/rust:1.95-bookworm AS builder
WORKDIR /app
COPY Cargo.toml Cargo.lock ./
COPY crates ./crates
COPY migrations ./migrations
COPY help ./help
RUN cargo build --release --locked --bin neolist-server --bin neolist-admin

FROM docker.io/library/debian:bookworm-slim
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 --create-home --shell /usr/sbin/nologin neolist
COPY --from=builder /app/target/release/neolist-server /usr/local/bin/neolist-server
COPY --from=builder /app/target/release/neolist-admin /usr/local/bin/neolist-admin
COPY help /usr/local/share/neolist/help
USER 10001
EXPOSE 8080
ENV NEOLIST_BIND_ADDR=0.0.0.0:8080
CMD ["neolist-server"]
