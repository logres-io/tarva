#!/usr/bin/env bash
set -euo pipefail

mode="${1:-}"
variant="${2:-$mode}"
cd "$(dirname "$0")"

SERONI_TS_DIR="../../../../seroni/ts"

case "$mode" in
  clean)
    rm -rf "out/$variant"
    ;;

  docker-bun)
    (cd "$SERONI_TS_DIR" && npx tsc -b packages/runtime)
    rm -rf node_modules bun.lock
    bun install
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
    (cd "$SERONI_TS_DIR" && npx tsc -b packages/runtime)
    rm -rf node_modules bun.lock
    bun install
    rm -rf out/docker-bun-aot
    mkdir -p out/docker-bun-aot
    bun_target="${BUN_TARGET:-bun-linux-x64}"
    bun build src/main.ts --compile --bytecode --target="$bun_target" --outfile out/docker-bun-aot/seroni-ts-bench
    cat << 'EOF' > out/docker-bun-aot/Dockerfile
FROM debian:bookworm-slim
WORKDIR /app
COPY seroni-ts-bench /app/seroni-ts-bench
EOF
    if [[ "${SKIP_DOCKER_BUILD:-0}" != "1" ]]; then
      docker build -q -t seroni-ts-bench:bun-aot out/docker-bun-aot >/dev/null
    fi
    ;;

  docker-node)
    (cd "$SERONI_TS_DIR" && npx tsc -b packages/runtime)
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
    if [[ "${SKIP_DOCKER_BUILD:-0}" != "1" ]]; then
      docker build -q -t seroni-ts-bench:node out/docker-node >/dev/null
    fi
    ;;

  *)
    echo "Usage: $0 {clean|docker-bun|docker-bun-aot|docker-node} [variant]" >&2
    exit 2
    ;;
esac
