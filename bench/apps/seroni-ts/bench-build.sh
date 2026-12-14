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
    mkdir -p out/docker-node
    npx tsc
    cp -R out/node out/docker-node/node
    cat << 'EOF' > out/docker-node/Dockerfile
FROM node:22-slim
WORKDIR /app
COPY . /app/
EOF
    # Note: builds from repo root context so workspace packages resolve cleanly in Linux
    docker build -q -t seroni-ts-bench:node -f - ../../.. << 'DOCKEREOF' >/dev/null
FROM node:22-slim
WORKDIR /app
COPY typescript /app/typescript
COPY bench/apps/seroni-ts/package.json bench/apps/seroni-ts/tsconfig.json /app/bench/apps/seroni-ts/
COPY bench/apps/seroni-ts/src /app/bench/apps/seroni-ts/src
COPY bench/apps/seroni-ts/out/node /app/out/node
RUN corepack enable && cd /app/typescript && pnpm install --prod && cd /app/bench/apps/seroni-ts && npm install --omit=dev || true
DOCKEREOF
    ;;

  *)
    echo "Usage: $0 {clean|node|bun|bun-aot|docker-node|docker-bun|docker-bun-aot} [variant]" >&2
    exit 2
    ;;
esac
