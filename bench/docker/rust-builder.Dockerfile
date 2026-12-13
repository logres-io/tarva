# The Rust toolchain with a C compiler and linker, built once so that the app's own build
# (rust.Dockerfile, run with --no-cache) compiles and nothing else.
FROM rust:1.100.1-slim-bookworm
RUN apt-get update \
 && apt-get install -y --no-install-recommends build-essential pkg-config libssl-dev \
 && rm -rf /var/lib/apt/lists/*
