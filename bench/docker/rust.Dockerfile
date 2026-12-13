# syntax=docker/dockerfile:1
# Laravel Rust, compiled in Linux from the crates the host already has (the cargoreg build
# context is ~/.cargo/registry; what is missing is downloaded), then copied onto a plain Debian
# image.
FROM larajava-bench-rustc AS build
WORKDIR /src
COPY . .
RUN --mount=type=bind,from=cargoreg,target=/host-registry \
    mkdir -p "$CARGO_HOME/registry" \
 && (cp -R /host-registry/cache /host-registry/index "$CARGO_HOME/registry/" 2>/dev/null || true) \
 && (cargo build --release --locked --offline || cargo build --release --locked)

FROM debian:bookworm-slim
WORKDIR /app
COPY --from=build /src/target/release/laravel-rust /app/laravel-rust
COPY public public
COPY resources/views resources/views
COPY storage storage
