#!/bin/sh
# Builds the Linux image of one of the stock apps for the pinned-CPU run. The manifests in this
# directory call it; the Tarva images are built by ../apps/tarva/bench-build.sh.
#
#   build.sh base            the helper image and the two builder images (once; downloads packages)
#   build.sh go|rust|php     that app's image
set -eu
cd "$(dirname "$0")"

case $1 in
  base)
    docker build -t seroni-bench-tools tools
    docker build -t seroni-bench-rustc -f rust-builder.Dockerfile tools
    docker build -t seroni-bench-php -f php-base.Dockerfile tools
    ;;

  go)
    # Cross-compiled on the Mac, as Go apps usually are; the image is the binary and its files.
    app=../apps/laravel-go
    rm -rf "$app/.docker"
    mkdir -p "$app/.docker"
    (cd "$app" && GOOS=linux GOARCH="$(go env GOARCH)" CGO_ENABLED=0 go build -a -o .docker/app .)
    cp -R "$app/public" "$app/storage" "$app/.docker/"
    docker build -q -t laravel-go-bench -f - "$app/.docker" >/dev/null <<'DOCKERFILE'
FROM debian:bookworm-slim
WORKDIR /app
COPY . .
DOCKERFILE
    ;;

  rust)
    app=../apps/laravel-rust
    mkdir -p "$HOME/.cargo/registry"
    docker build --no-cache -q -t laravel-rust-bench -f rust.Dockerfile \
      --build-context cargoreg="$HOME/.cargo/registry" "$app" >/dev/null
    rm -rf "$app/.docker"
    mkdir -p "$app/.docker"
    id=$(docker create laravel-rust-bench)
    docker cp "$id:/app/laravel-rust" "$app/.docker/laravel-rust" >/dev/null
    docker rm "$id" >/dev/null
    ;;

  php)
    app=../apps/laravel-php
    rm -rf "$app/.docker"
    mkdir -p "$app/.docker"
    # Laravel reads these from .env when it caches its configuration.
    env | grep -E '^(APP|LOG|DB|SESSION|CACHE|QUEUE|BROADCAST|MAIL|OCTANE)_[A-Z_]*=' >"$app/.docker/.env"
    cache=${COMPOSER_CACHE_DIR:-$HOME/Library/Caches/composer}
    mkdir -p "$cache"
    docker build --no-cache -q -t laravel-php-bench -f php.Dockerfile \
      --build-context benchenv="$app/.docker" \
      --build-context composercache="$cache" "$app" >/dev/null
    rm -rf "$app/.docker"
    ;;

  seroni)
    app=../apps/seroni-go
    rm -rf "$app/.docker"
    mkdir -p "$app/.docker"
    (cd "$app" && go mod tidy && GOOS=linux GOARCH="$(go env GOARCH)" CGO_ENABLED=0 go build -o .docker/app .)
    cp -R "$app/config" "$app/.docker/"
    docker build -q -t seroni-go-bench -f - "$app/.docker" >/dev/null <<'DOCKERFILE'
FROM debian:bookworm-slim
WORKDIR /app
COPY . .
DOCKERFILE
    ;;

  *)
    echo "usage: build.sh base|go|rust|php|seroni" >&2
    exit 2
    ;;
esac
