#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

mise exec -- ../../../java/gradlew installDist --refresh-dependencies --console=plain
rm -rf .docker
mkdir -p .docker
cp -R build/install/seroni-java/lib .docker/lib
cp -R config .docker/config

docker build -q -t seroni-java-bench -f - .docker >/dev/null <<'DOCKERFILE'
FROM eclipse-temurin:27-jdk
WORKDIR /app
COPY lib /app/lib
COPY config /app/config
DOCKERFILE
echo "Built seroni-java-bench image."
