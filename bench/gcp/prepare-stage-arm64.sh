#!/usr/bin/env bash
set -euo pipefail

TARVA_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SERONI_ROOT="${SERONI_ROOT:-$TARVA_ROOT/../seroni}"
STAGE="/tmp/gcp-bench-stage-arm64"
OUT_TAR="/tmp/gcp-bench-stage-arm64.tar.gz"

rm -rf "$STAGE" "$OUT_TAR"
mkdir -p "$STAGE/bench/apps" "$STAGE/bench/docker" "$STAGE/bench/db" "$STAGE/bench/harness" "$STAGE/bench/gcp/manifests"

echo "» 1. Cross-compiling bench-harness (linux/arm64)..."
(cd "$TARVA_ROOT/bench/harness" && GOOS=linux GOARCH=arm64 CGO_ENABLED=0 go build -o "$STAGE/bench/harness/bench-harness" .)
cp -R "$TARVA_ROOT/bench/harness/scripts" "$STAGE/bench/harness/scripts"

echo "» 2. Copying DB schema, seed, and Docker manifests/tools..."
cp "$TARVA_ROOT/bench/db/schema.sql" "$TARVA_ROOT/bench/db/seed.sql" "$STAGE/bench/db/"
cp -R "$TARVA_ROOT/bench/docker/tools" "$STAGE/bench/docker/tools"
cp "$TARVA_ROOT/bench/docker/rust-builder.Dockerfile" "$TARVA_ROOT/bench/docker/rust.Dockerfile" "$TARVA_ROOT/bench/docker/perry-builder.Dockerfile" "$STAGE/bench/docker/"
cp "$TARVA_ROOT/bench/gcp/manifests/"*.json "$STAGE/bench/gcp/manifests/"

echo "» 3. Cross-compiling Go apps (seroni-go, laravel-go) for linux/arm64..."
mkdir -p "$STAGE/bench/apps/seroni-go/.docker"
(cd "$TARVA_ROOT/bench/apps/seroni-go" && GOOS=linux GOARCH=arm64 CGO_ENABLED=0 go build -o "$STAGE/bench/apps/seroni-go/.docker/app" .)
cp -R "$TARVA_ROOT/bench/apps/seroni-go/config" "$STAGE/bench/apps/seroni-go/.docker/config"

mkdir -p "$STAGE/bench/apps/laravel-go/.docker"
(cd "$TARVA_ROOT/bench/apps/laravel-go" && GOOS=linux GOARCH=arm64 CGO_ENABLED=0 go build -o "$STAGE/bench/apps/laravel-go/.docker/app" .)
cp -R "$TARVA_ROOT/bench/apps/laravel-go/public" "$TARVA_ROOT/bench/apps/laravel-go/storage" "$STAGE/bench/apps/laravel-go/.docker/"

echo "» 4. Staging JVM & Native PGO source jars (tarva-default-jvm, tarva-native-pgo, seroni-java-iouring, seroni-java-native-pgo)..."
(cd "$TARVA_ROOT/bench/apps/tarva" && mise exec java@temurin-27.0.1.1+4 -- ../../../java/gradlew -p . --no-daemon --console=plain -q installDist)
mkdir -p "$STAGE/bench/apps/tarva/out/linux-default-jvm"
cp -Rp "$TARVA_ROOT/bench/apps/tarva/build/install/tarva-bench/lib" "$STAGE/bench/apps/tarva/out/linux-default-jvm/lib"
(cd "$STAGE/bench/apps/tarva/out/linux-default-jvm" && printf -- '-cp\n%s\n' "$(ls lib/*.jar | sort | paste -sd: -)" >classpath.args)

(cd "$TARVA_ROOT/bench/apps/tarva" && mise exec java@temurin-27.0.1.1+4 -- ../../../java/gradlew -p . --no-daemon --console=plain -q -Ptarva.release=25 installDist)
mkdir -p "$STAGE/bench/apps/tarva/out/linux-native-pgo-src"
cp -Rp "$TARVA_ROOT/bench/apps/tarva/build/release25/install/tarva-bench/lib" "$STAGE/bench/apps/tarva/out/linux-native-pgo-src/lib"
cp -Rp "$TARVA_ROOT/bench/apps/tarva/native" "$STAGE/bench/apps/tarva/out/linux-native-pgo-src/native"
cp "$TARVA_ROOT/bench/apps/tarva/exercise.sh" "$STAGE/bench/apps/tarva/exercise.sh"

(cd "$TARVA_ROOT/bench/apps/seroni-java" && mise exec -- ../../../java/gradlew installDist --refresh-dependencies --console=plain -q)
rm -rf "$TARVA_ROOT/bench/apps/seroni-java/.docker"
mkdir -p "$TARVA_ROOT/bench/apps/seroni-java/.docker"
cp -Rp "$TARVA_ROOT/bench/apps/seroni-java/build/install/seroni-java/lib" "$TARVA_ROOT/bench/apps/seroni-java/.docker/lib"
cp -Rp "$TARVA_ROOT/bench/apps/seroni-java/config" "$TARVA_ROOT/bench/apps/seroni-java/.docker/config"

mkdir -p "$STAGE/bench/apps/seroni-java/.docker"
cp -Rp "$TARVA_ROOT/bench/apps/seroni-java/.docker/lib" "$TARVA_ROOT/bench/apps/seroni-java/.docker/config" "$STAGE/bench/apps/seroni-java/.docker/"
mkdir -p "$STAGE/bench/apps/seroni-java/out/linux-native-pgo-src"
cp -Rp "$TARVA_ROOT/bench/apps/seroni-java/.docker/lib" "$STAGE/bench/apps/seroni-java/out/linux-native-pgo-src/lib"
cp -Rp "$TARVA_ROOT/bench/apps/seroni-java/.docker/config" "$STAGE/bench/apps/seroni-java/out/linux-native-pgo-src/config"
cp -Rp "$TARVA_ROOT/bench/apps/seroni-java/native" "$STAGE/bench/apps/seroni-java/out/linux-native-pgo-src/native"

echo "» 5. Building & staging TypeScript bundles (Tarva TS & Seroni TS for Bun AOT linux-arm64 and Node)..."
(cd "$TARVA_ROOT/bench/apps/tarva-ts" && SKIP_DOCKER_BUILD=1 BUN_TARGET=bun-linux-arm64 ./bench-build.sh docker-bun-aot && SKIP_DOCKER_BUILD=1 ./bench-build.sh docker-node)
(cd "$TARVA_ROOT/bench/apps/seroni-ts" && SKIP_DOCKER_BUILD=1 BUN_TARGET=bun-linux-arm64 ./bench-build.sh docker-bun-aot && SKIP_DOCKER_BUILD=1 ./bench-build.sh docker-node)

mkdir -p "$STAGE/bench/apps/tarva-ts/out/docker-bun-aot" "$STAGE/bench/apps/tarva-ts/out/docker-node"
cp -Rp "$TARVA_ROOT/bench/apps/tarva-ts/out/docker-bun-aot/." "$STAGE/bench/apps/tarva-ts/out/docker-bun-aot/"
cp -Rp "$TARVA_ROOT/bench/apps/tarva-ts/out/docker-node/." "$STAGE/bench/apps/tarva-ts/out/docker-node/"

# The app with its packages, for Perry to compile on the VM.
mkdir -p "$STAGE/bench/apps/tarva-ts/perry-src"
rsync -aL --exclude='uWebSockets.js' --exclude='.cache' --exclude='.bin' \
  "$TARVA_ROOT/bench/apps/tarva-ts/package.json" "$TARVA_ROOT/bench/apps/tarva-ts/tsconfig.json" \
  "$TARVA_ROOT/bench/apps/tarva-ts/src" "$TARVA_ROOT/bench/apps/tarva-ts/node_modules" \
  "$STAGE/bench/apps/tarva-ts/perry-src/"

mkdir -p "$STAGE/bench/apps/seroni-ts/out/docker-bun-aot" "$STAGE/bench/apps/seroni-ts/out/docker-node"
cp -Rp "$TARVA_ROOT/bench/apps/seroni-ts/out/docker-bun-aot/." "$STAGE/bench/apps/seroni-ts/out/docker-bun-aot/"
cp -Rp "$TARVA_ROOT/bench/apps/seroni-ts/out/docker-node/." "$STAGE/bench/apps/seroni-ts/out/docker-node/"

echo "» 6. Staging Rust sources (seroni-rust & laravel-rust)..."
mkdir -p "$STAGE/bench/apps/seroni-rust-src/bench"
cp "$TARVA_ROOT/bench/apps/seroni-rust/Cargo.toml" "$STAGE/bench/apps/seroni-rust-src/bench/Cargo.toml"
cp -Rp "$TARVA_ROOT/bench/apps/seroni-rust/src" "$TARVA_ROOT/bench/apps/seroni-rust/config" "$STAGE/bench/apps/seroni-rust-src/bench/"
cp "$SERONI_ROOT/rust/Cargo.toml" "$SERONI_ROOT/rust/Cargo.lock" "$STAGE/bench/apps/seroni-rust-src/"
cp -Rp "$SERONI_ROOT/rust/crates" "$STAGE/bench/apps/seroni-rust-src/crates"
mkdir -p "$STAGE/bench/apps/seroni-rust/src"
cp -Rp "$TARVA_ROOT/bench/apps/seroni-rust/src/." "$STAGE/bench/apps/seroni-rust/src/"
python3 - <<'PY'
from pathlib import Path
ws = Path("/tmp/gcp-bench-stage-arm64/bench/apps/seroni-rust-src/Cargo.toml")
ws.write_text(ws.read_text().replace(
    'members = ["crates/*", "conformance", "examples/*", "tools/*"]',
    'members = ["crates/*", "bench"]'
))
bc = Path("/tmp/gcp-bench-stage-arm64/bench/apps/seroni-rust-src/bench/Cargo.toml")
bc.write_text(bc.read_text().replace('vendor-seroni/crates/', '../crates/'))
PY

mkdir -p "$STAGE/bench/apps/laravel-rust"
rsync -a \
  --exclude='target' \
  --exclude='node_modules' \
  --exclude='.docker' \
  --exclude='.git' \
  "$TARVA_ROOT/bench/apps/laravel-rust/" "$STAGE/bench/apps/laravel-rust/"

echo "» 7. Archiving $OUT_TAR..."
COPYFILE_DISABLE=1 tar -czf "$OUT_TAR" -C "$STAGE" .
ls -lh "$OUT_TAR"
