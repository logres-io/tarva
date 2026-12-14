#!/usr/bin/env bash
set -euo pipefail

mode="${1:-}"
variant="${2:-$mode}"
cd "$(dirname "$0")"

case "$mode" in
  clean)
    rm -rf "out/$variant"
    ;;

  node)
    # Build workspace packages first so dist/ is current, then compile this app to out/node
    (cd ../../../typescript && pnpm run typecheck)
    if [[ ! -d node_modules ]]; then
      bun install
    fi
    rm -rf out/node
    npx tsc
    ;;

  bun)
    (cd ../../../typescript && pnpm run typecheck)
    if [[ ! -d node_modules ]]; then
      bun install
    fi
    rm -rf out/bun
    mkdir -p out/bun
    bun build src/main.ts --target=bun --outdir out/bun
    ;;

  bun-aot)
    (cd ../../../typescript && pnpm run typecheck)
    if [[ ! -d node_modules ]]; then
      bun install
    fi
    rm -rf out/bun-aot
    mkdir -p out/bun-aot
    bun build src/main.ts --compile --bytecode --outfile out/bun-aot/seroni-ts-bench
    ;;

  docker-bun)
    (cd ../../../typescript && pnpm run typecheck)
    if [[ ! -d node_modules ]]; then
      bun install
    fi
    rm -rf out/docker-bun
    mkdir -p out/docker-bun
    bun build src/main.ts --target=bun --outdir out/docker-bun
    cat << 'EOF' > out/docker-bun/Dockerfile
FROM oven/bun:1-slim
WORKDIR /app
COPY main.js /app/main.js
EOF
    docker build -q -t seroni-ts-bench:bun out/docker-bun >/dev/null
    ;;

  docker-bun-aot)
    (cd ../../../typescript && pnpm run typecheck)
    if [[ ! -d node_modules ]]; then
      bun install
    fi
    rm -rf out/docker-bun-aot
    mkdir -p out/docker-bun-aot
    arch="$(uname -m)"
    bun_target="bun-linux-arm64"
    [[ "$arch" == "x86_64" ]] && bun_target="bun-linux-x64"
    bun build src/main.ts --compile --bytecode --target="$bun_target" --outfile out/docker-bun-aot/seroni-ts-bench
    cat << 'EOF' > out/docker-bun-aot/Dockerfile
FROM debian:bookworm-slim
WORKDIR /app
COPY seroni-ts-bench /app/seroni-ts-bench
EOF
    docker build -q -t seroni-ts-bench:bun-aot out/docker-bun-aot >/dev/null
    ;;

  docker-node)
    (cd ../../../typescript && pnpm run typecheck)
    if [[ ! -d node_modules ]]; then
      bun install
    fi
    rm -rf out/docker-node
    mkdir -p out/docker-node/node_modules
    bun build src/main.ts --target=node --external=uWebSockets.js --external=postgres --outdir out/docker-node
    cp -RL node_modules/uWebSockets.js out/docker-node/node_modules/uWebSockets.js
    cp -RL node_modules/postgres out/docker-node/node_modules/postgres
    cat << 'EOF' > out/docker-node/package.json
{"name":"seroni-ts-bench-node","type":"module","private":true}
EOF
    cat << 'EOF' > out/docker-node/Dockerfile
FROM node:24-trixie-slim
WORKDIR /app
COPY package.json main.js /app/
COPY node_modules /app/node_modules
EOF
    docker build -q -t seroni-ts-bench:node out/docker-node >/dev/null
    ;;

  *)
    echo "Usage: $0 {clean|node|bun|bun-aot|docker-node|docker-bun|docker-bun-aot} [variant]" >&2
    exit 2
    ;;
esac
