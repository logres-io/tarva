#!/usr/bin/env bash
set -euo pipefail

mode="${1:-}"
variant="${2:-$mode}"
perry_version="${PERRY_VERSION:-0.5.1665}"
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
    bun build src/main.ts --compile --bytecode --outfile out/bun-aot/tarva-ts-bench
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
    docker build -q -t tarva-ts-bench:bun out/docker-bun >/dev/null
    ;;

  docker-bun-aot)
    (cd ../../../typescript && pnpm run typecheck)
    rm -rf node_modules bun.lock
    bun install
    rm -rf out/docker-bun-aot
    mkdir -p out/docker-bun-aot
    arch="$(uname -m)"
    default_target="bun-linux-arm64"
    [[ "$arch" == "x86_64" ]] && default_target="bun-linux-x64"
    bun_target="${BUN_TARGET:-$default_target}"
    bun build src/main.ts --compile --bytecode --target="$bun_target" --outfile out/docker-bun-aot/tarva-ts-bench
    cat << 'EOF' > out/docker-bun-aot/Dockerfile
FROM debian:bookworm-slim
WORKDIR /app
COPY tarva-ts-bench /app/tarva-ts-bench
EOF
    if [[ "${SKIP_DOCKER_BUILD:-0}" != "1" ]]; then
      docker build -q -t tarva-ts-bench:bun-aot out/docker-bun-aot >/dev/null
    fi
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
{"name":"tarva-ts-bench-node","type":"module","private":true}
EOF
    cat << 'EOF' > out/docker-node/Dockerfile
FROM node:24-trixie-slim
WORKDIR /app
COPY package.json main.js /app/
COPY node_modules /app/node_modules
EOF
    if [[ "${SKIP_DOCKER_BUILD:-0}" != "1" ]]; then
      docker build -q -t tarva-ts-bench:node out/docker-node >/dev/null
    fi
    ;;

  perry)
    # Perry (https://perryts.com) compiles the app ahead of time to a native binary.
    # HTTP goes through node:http, because uWebSockets.js is a V8 addon Perry cannot load.
    (cd ../../../typescript && pnpm run typecheck)
    if [[ ! -d node_modules ]]; then
      bun install
    fi
    rm -rf out/perry
    mkdir -p out/perry
    PERRY_NO_TELEMETRY=1 npx --yes "@perryts/perry@$perry_version" \
      compile src/main.ts -o out/perry/tarva-ts-bench
    ;;

  docker-perry)
    (cd ../../../typescript && pnpm run typecheck)
    if [[ ! -d node_modules ]]; then
      bun install
    fi
    rm -rf out/docker-perry
    mkdir -p out/docker-perry
    docker build -q -t "tarva-perry-builder:$perry_version" \
      --build-arg "PERRY_VERSION=$perry_version" \
      -f ../../docker/perry-builder.Dockerfile ../../docker/tools >/dev/null
    # Compile a copy inside the container: Perry writes its caches into node_modules.
    docker run --rm -v "$PWD:/app:ro" -v "$PWD/out/docker-perry:/out" \
      "tarva-perry-builder:$perry_version" sh -euc '
        mkdir /work/app
        cd /app && cp -RL package.json tsconfig.json src node_modules /work/app/
        cd /work/app && perry compile src/main.ts -o /out/tarva-ts-bench'
    cat << 'EOF' > out/docker-perry/Dockerfile
FROM debian:trixie-slim
WORKDIR /app
COPY tarva-ts-bench /app/tarva-ts-bench
EOF
    if [[ "${SKIP_DOCKER_BUILD:-0}" != "1" ]]; then
      docker build -q -t tarva-ts-bench:perry out/docker-perry >/dev/null
    fi
    ;;

  *)
    echo "Usage: $0 {clean|node|bun|bun-aot|perry|docker-node|docker-bun|docker-bun-aot|docker-perry} [variant]" >&2
    exit 2
    ;;
esac
