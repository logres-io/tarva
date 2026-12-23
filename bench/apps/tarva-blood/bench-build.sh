#!/usr/bin/env bash
# Builds blood/apps/posts: `build` into out/ beside this script (needs `blood`,
# https://blood-lang.org), `docker` as the Linux image tarva-blood-bench (needs only Docker).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
PATH="$HOME/.blood/bin:$PATH"

case "${1:-}" in
  clean) rm -rf "$here/out" ;;
  build)
    mkdir -p "$here/out"
    cd "$here/../../../blood"
    blood build --release posts.main -o "$here/out/posts"
    ;;
  docker)
    docker build -q -t tarva-blood-bench -f "$here/../../docker/blood.Dockerfile" "$here/../../../blood" >/dev/null
    # The binary on its own, so the harness can report its size.
    mkdir -p "$here/out/docker"
    id="$(docker create tarva-blood-bench)"
    docker cp "$id:/app/posts" "$here/out/docker/posts" >/dev/null
    docker rm "$id" >/dev/null
    ;;
  *) echo "usage: $0 clean|build|docker" >&2; exit 2 ;;
esac
