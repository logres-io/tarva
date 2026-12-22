#!/bin/sh
set -eu
cd "$(dirname "$0")"
rm -rf .docker
mkdir -p .docker/bench
cp Cargo.toml .docker/bench/Cargo.toml
cp -R src config .docker/bench/
cp ../../../../seroni/rust/Cargo.toml \
   ../../../../seroni/rust/Cargo.lock \
   .docker/
cp -R ../../../../seroni/rust/crates .docker/crates

python3 - <<'PY'
from pathlib import Path
ws = Path(".docker/Cargo.toml")
ws.write_text(ws.read_text().replace(
    'members = ["crates/*", "conformance", "examples/*", "tools/*"]',
    'members = ["crates/*", "bench"]'
))
bc = Path(".docker/bench/Cargo.toml")
bc.write_text(bc.read_text().replace('vendor-seroni/crates/', '../crates/'))
PY

cat > .docker/Dockerfile <<'DOCKERFILE'
# syntax=docker/dockerfile:1
FROM seroni-bench-rustc AS build
WORKDIR /src
COPY . .
RUN --mount=type=bind,from=cargoreg,target=/host-registry \
    mkdir -p "$CARGO_HOME/registry" \
 && (cp -R /host-registry/cache /host-registry/index "$CARGO_HOME/registry/" 2>/dev/null || true) \
 && cargo build --release --bin seroni-bench

FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /src/target/release/seroni-bench /app/seroni-bench
COPY bench/config /app/config
DOCKERFILE

mkdir -p "$HOME/.cargo/registry"
docker build -t seroni-rust-bench -f .docker/Dockerfile \
  --build-context cargoreg="$HOME/.cargo/registry" .docker
rm -rf .docker
