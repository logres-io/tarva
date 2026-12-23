#!/usr/bin/env bash
set -euo pipefail

export DEBIAN_FRONTEND=noninteractive

echo "=== [1/6] Mounting Local NVMe SSD (ARM64 Google Axion) ==="
NVME_DEV=""
for dev in /dev/disk/by-id/google-local-nvme-ssd-0 /dev/nvme*n1; do
  if [ -b "$dev" ] && ! mount | grep -q "$dev"; then
    if ! lsblk -no MOUNTPOINT "$dev" | grep -q '^/$'; then
      NVME_DEV="$dev"
      break
    fi
  fi
done
if [ -z "$NVME_DEV" ]; then
  echo "ERROR: no unmounted Local NVMe SSD found" >&2
  lsblk
  exit 1
fi
echo "Using Local NVMe device: $NVME_DEV"
mkfs.ext4 -F -q "$NVME_DEV"
mkdir -p /mnt/nvme
mount -o discard,defaults,noatime "$NVME_DEV" /mnt/nvme
mkdir -p /mnt/nvme/docker /mnt/nvme/pgdata /mnt/nvme/work /mnt/nvme/results

echo "=== [2/6] Installing Docker and pointing data-root to Local NVMe ==="
apt-get update -qq
apt-get install -y -qq docker.io docker-buildx >/dev/null
systemctl stop docker || true
mkdir -p /etc/docker
cat > /etc/docker/daemon.json <<'EOF'
{
  "data-root": "/mnt/nvme/docker"
}
EOF
systemctl start docker
docker info --format 'Docker Root: {{.DockerRootDir}} | Arch: {{.Architecture}} | CPUs: {{.NCPU}} | Mem: {{.MemTotal}}'

echo "=== [3/6] Unpacking ARM64 staging bundle onto Local NVMe ==="
tar --warning=no-unknown-keyword -xzf /tmp/gcp-bench-stage-arm64.tar.gz -C /mnt/nvme/work
cd /mnt/nvme/work

echo "=== [4/6] Starting PostgreSQL 18 directly on Local NVMe SSD ==="
docker rm -f seroni-bench-pg >/dev/null 2>&1 || true
docker run -d --name seroni-bench-pg \
  -e POSTGRES_HOST_AUTH_METHOD=trust \
  -v /mnt/nvme/pgdata:/var/lib/postgresql \
  -p 127.0.0.1:55432:5432 \
  postgres:18-alpine \
  -c max_connections=200 \
  -c shared_buffers=1GB \
  -c synchronous_commit=on \
  -c wal_compression=on \
  -c checkpoint_timeout=15min \
  -c max_wal_size=4GB >/dev/null

pg_ready=0
for i in $(seq 1 40); do
  if docker exec seroni-bench-pg pg_isready -U postgres >/dev/null 2>&1; then
    pg_ready=1
    break
  fi
  sleep 0.5
done
if [ "$pg_ready" != "1" ]; then
  docker logs seroni-bench-pg >&2 || true
  exit 1
fi
docker exec seroni-bench-pg psql -U postgres -c "CREATE DATABASE bench_template" >/dev/null
docker exec -i seroni-bench-pg psql -U postgres -d bench_template < bench/db/schema.sql >/dev/null
docker exec -i seroni-bench-pg psql -U postgres -d bench_template < bench/db/seed.sql >/dev/null
echo "PostgreSQL 18 seeded on Local NVMe SSD."

echo "=== [5/6] Building all 13 Linux arm64 Docker images ==="
docker build -q -t seroni-bench-tools bench/docker/tools >/dev/null &
p_tools=$!
docker build -q -t seroni-bench-rustc -f bench/docker/rust-builder.Dockerfile bench/docker/tools >/dev/null &
p_rustc=$!

docker build -q -t seroni-go-bench -f - bench/apps/seroni-go/.docker >/dev/null <<'DOCKERFILE' &
FROM debian:bookworm-slim
WORKDIR /app
COPY . .
DOCKERFILE
p_sgo=$!

docker build -q -t laravel-go-bench -f - bench/apps/laravel-go/.docker >/dev/null <<'DOCKERFILE' &
FROM debian:bookworm-slim
WORKDIR /app
COPY . .
DOCKERFILE
p_lgo=$!

docker build -q -t seroni-java-bench -f - bench/apps/seroni-java/.docker >/dev/null <<'DOCKERFILE' &
FROM eclipse-temurin:27-jdk
WORKDIR /app
COPY lib /app/lib
COPY config /app/config
DOCKERFILE
p_sjava=$!

docker build -q -t tarva-bench:linux-default-jvm -f - bench/apps/tarva/out/linux-default-jvm >/dev/null <<'DOCKERFILE' &
FROM eclipse-temurin:27-jdk
WORKDIR /app
COPY . .
DOCKERFILE
p_tjvm=$!

docker build -q -t tarva-ts-bench:bun-aot bench/apps/tarva-ts/out/docker-bun-aot >/dev/null &
p_ttsb=$!
docker build -q -t tarva-ts-bench:node bench/apps/tarva-ts/out/docker-node >/dev/null &
p_ttsn=$!
docker build -q -t seroni-ts-bench:bun-aot bench/apps/seroni-ts/out/docker-bun-aot >/dev/null &
p_stsb=$!
docker build -q -t seroni-ts-bench:node bench/apps/seroni-ts/out/docker-node >/dev/null &
p_stsn=$!

wait $p_tools $p_rustc $p_sgo $p_lgo $p_sjava $p_tjvm $p_ttsb $p_ttsn $p_stsb $p_stsn
echo "Fast images + base builders ready."

docker build -q -t tarva-perry-builder -f bench/docker/perry-builder.Dockerfile bench/docker/tools >/dev/null
# Perry compiles for the machine it runs on, so the app is built here and not staged.
mkdir -p bench/apps/tarva-ts/out/docker-perry
docker run --rm -v "$PWD/bench/apps/tarva-ts/perry-src:/work/app" -v "$PWD/bench/apps/tarva-ts/out/docker-perry:/out" \
  -w /work/app tarva-perry-builder perry compile src/main.ts -o /out/tarva-ts-bench >/tmp/perry-build.log 2>&1 \
  || { tail -40 /tmp/perry-build.log >&2; exit 1; }
docker build -q -t tarva-ts-bench:perry -f - bench/apps/tarva-ts/out/docker-perry >/dev/null <<'DOCKERFILE'
FROM debian:trixie-slim
WORKDIR /app
COPY tarva-ts-bench /app/tarva-ts-bench
DOCKERFILE
echo "Tarva TS Perry image ready."

# Native ARM64 Rust images
cat > bench/apps/seroni-rust-src/Dockerfile <<'DOCKERFILE'
FROM seroni-bench-rustc AS build
WORKDIR /src
COPY . .
RUN cargo build --release --bin seroni-bench
FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /src/target/release/seroni-bench /app/seroni-bench
COPY bench/config /app/config
DOCKERFILE

cat > bench/apps/laravel-rust/Dockerfile.gcp <<'DOCKERFILE'
FROM seroni-bench-rustc AS build
WORKDIR /src
COPY . .
RUN cargo build --release --locked
FROM debian:bookworm-slim
WORKDIR /app
COPY --from=build /src/target/release/laravel-rust /app/laravel-rust
COPY public public
COPY resources/views resources/views
COPY storage storage
DOCKERFILE

docker build -q -t seroni-rust-bench -f bench/apps/seroni-rust-src/Dockerfile bench/apps/seroni-rust-src >/dev/null &
p_srust=$!
docker build -q -t laravel-rust-bench -f bench/apps/laravel-rust/Dockerfile.gcp bench/apps/laravel-rust >/dev/null &
p_lrust=$!

PG_IP=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' seroni-bench-pg)

# --- GraalVM 25 Native PGO #1: Tarva Java Native PGO (ARM64 Neoverse V2) ---
TARVA_NATIVE_SRC="bench/apps/tarva/out/linux-native-pgo-src"
build_tarva_native() {
  local tag="$1"
  local extra="$2"
  docker build --no-cache -q --build-arg "EXTRA=$extra" -t "$tag" -f - "$TARVA_NATIVE_SRC" >/dev/null <<'DOCKERFILE'
FROM container-registry.oracle.com/graalvm/native-image:25 AS build
ARG EXTRA=""
WORKDIR /w
COPY . .
RUN native-image --no-fallback \
      --initialize-at-run-time=io.netty.internal.tcnative,io.netty.handler.ssl,io.netty.handler.codec.quic,io.netty.handler.codec.http3 \
      -H:+UnlockExperimentalVMOptions -H:+SharedArenaSupport -H:ConfigurationFileDirectories=native \
      -H:-UnlockExperimentalVMOptions \
      $EXTRA -cp 'lib/*' -o tarva-bench app.Main
FROM debian:bookworm-slim
WORKDIR /app
COPY --from=build /w/tarva-bench /app/tarva-bench
DOCKERFILE
}

echo "Building Tarva Java Native PGO (ARM64 instrument -> train -> PGO)..."
build_tarva_native "tarva-bench:linux-native-pgo-inst" "--pgo-instrument"
docker exec seroni-bench-pg psql -U postgres -c "DROP DATABASE IF EXISTS bench_tarva_native" >/dev/null
docker exec seroni-bench-pg psql -U postgres -c "CREATE DATABASE bench_tarva_native TEMPLATE bench_template" >/dev/null
docker rm -f lb-train-tarva >/dev/null 2>&1 || true
docker run -d --name lb-train-tarva --network host --cpuset-cpus 0-3 -w /app \
  -e APP_ENV=production -e APP_DEBUG=false -e HTTP_HOST=0.0.0.0 -e HTTP_PORT=8101 \
  -e DATABASE_URL="postgres://postgres@$PG_IP:5432/bench_tarva_native" -e DB_MAX_CONNECTIONS=16 \
  tarva-bench:linux-native-pgo-inst /app/tarva-bench -Xmx64m serve >/dev/null
docker run --rm --network host --cpuset-cpus 4-7 \
  -v "$PWD/bench/apps/tarva/exercise.sh:/exercise.sh:ro" \
  -v "$PWD/bench/harness/scripts:/scripts:ro" \
  seroni-bench-tools sh /exercise.sh "http://127.0.0.1:8101" /scripts >/dev/null
docker stop -t 60 lb-train-tarva >/dev/null
docker cp lb-train-tarva:/app/default.iprof "$TARVA_NATIVE_SRC/default.iprof" >/dev/null
docker rm -f lb-train-tarva >/dev/null
build_tarva_native "tarva-bench:linux-native-pgo" "--pgo=default.iprof -march=native"
docker rmi tarva-bench:linux-native-pgo-inst >/dev/null 2>&1 || true
mkdir -p bench/apps/tarva/out/linux-native-pgo
id=$(docker create tarva-bench:linux-native-pgo)
docker cp "$id:/app/tarva-bench" bench/apps/tarva/out/linux-native-pgo/tarva-bench >/dev/null
docker rm "$id" >/dev/null
echo "Tarva Java Native PGO ready."

# --- GraalVM 25 Native PGO #2: Seroni Java Native PGO (ARM64 Neoverse V2) ---
SERONI_NATIVE_SRC="bench/apps/seroni-java/out/linux-native-pgo-src"
build_seroni_native() {
  local tag="$1"
  local extra="$2"
  docker build --no-cache -q --build-arg "EXTRA=$extra" -t "$tag" -f - "$SERONI_NATIVE_SRC" >/dev/null <<'DOCKERFILE'
FROM container-registry.oracle.com/graalvm/native-image:25 AS build
ARG EXTRA=""
WORKDIR /w
COPY . .
RUN native-image --no-fallback \
      --initialize-at-build-time=org.slf4j,ch.qos.logback \
      --initialize-at-run-time=io.netty.internal.tcnative,io.netty.handler.ssl,io.netty.handler.codec.quic,io.netty.handler.codec.http3 \
      -H:+UnlockExperimentalVMOptions -H:+SharedArenaSupport -H:ConfigurationFileDirectories=native \
      -H:-UnlockExperimentalVMOptions \
      $EXTRA -cp 'lib/*' -o seroni-java-bench seronibench.Main
FROM debian:bookworm-slim
WORKDIR /app
COPY --from=build /w/seroni-java-bench /app/seroni-java-bench
COPY config /app/config
DOCKERFILE
}

echo "Building Seroni Java Native PGO (ARM64 instrument -> train -> PGO)..."
build_seroni_native "seroni-java-bench:native-pgo-inst" "--pgo-instrument"
docker exec seroni-bench-pg psql -U postgres -c "DROP DATABASE IF EXISTS bench_seroni_java_native" >/dev/null
docker exec seroni-bench-pg psql -U postgres -c "CREATE DATABASE bench_seroni_java_native TEMPLATE bench_template" >/dev/null
docker rm -f lb-train-seroni >/dev/null 2>&1 || true
docker run -d --name lb-train-seroni --network host --cpuset-cpus 0-3 -w /app \
  -e APP_ENV=prod -e APP_LOG_LEVEL=warn -e HTTP_HOST=0.0.0.0 -e HTTP_PORT=8117 \
  -e DATABASE_INSTANCES_MAIN_URL="jdbc:postgresql://$PG_IP:5432/bench_seroni_java_native" \
  -e DATABASE_INSTANCES_MAIN_USERNAME=postgres -e DATABASE_INSTANCES_MAIN_PASSWORD="" \
  -e DATABASE_INSTANCES_MAIN_POOL_MAX=16 -e DATABASE_INSTANCES_MAIN_MIGRATE=false \
  seroni-java-bench:native-pgo-inst /app/seroni-java-bench -Xmx64m >/dev/null
docker run --rm --network host --cpuset-cpus 4-7 \
  -v "$PWD/bench/apps/tarva/exercise.sh:/exercise.sh:ro" \
  -v "$PWD/bench/harness/scripts:/scripts:ro" \
  seroni-bench-tools sh /exercise.sh "http://127.0.0.1:8117" /scripts >/dev/null
docker stop -t 60 lb-train-seroni >/dev/null
docker cp lb-train-seroni:/app/default.iprof "$SERONI_NATIVE_SRC/default.iprof" >/dev/null
docker rm -f lb-train-seroni >/dev/null
build_seroni_native "seroni-java-bench:native-pgo" "--pgo=default.iprof -march=native"
docker rmi seroni-java-bench:native-pgo-inst >/dev/null 2>&1 || true
mkdir -p bench/apps/seroni-java/out/linux-native-pgo
id=$(docker create seroni-java-bench:native-pgo)
docker cp "$id:/app/seroni-java-bench" bench/apps/seroni-java/out/linux-native-pgo/seroni-java-bench >/dev/null
docker rm "$id" >/dev/null
echo "Seroni Java Native PGO ready."

wait $p_srust $p_lrust
mkdir -p bench/apps/laravel-rust/.docker
id=$(docker create laravel-rust-bench)
docker cp "$id:/app/laravel-rust" bench/apps/laravel-rust/.docker/laravel-rust >/dev/null
docker rm "$id" >/dev/null
echo "All 13 Linux arm64 images built!"

MANIFESTS=(
  bench/gcp/manifests/tarva-default-jvm.json
  bench/gcp/manifests/tarva-native-pgo.json
  bench/gcp/manifests/tarva-ts-bun-aot.json
  bench/gcp/manifests/tarva-ts-node.json
  bench/gcp/manifests/tarva-ts-perry.json
  bench/gcp/manifests/seroni-java-iouring.json
  bench/gcp/manifests/seroni-java-native-pgo.json
  bench/gcp/manifests/seroni-go-heap.json
  bench/gcp/manifests/seroni-rust.json
  bench/gcp/manifests/seroni-ts-bun-aot.json
  bench/gcp/manifests/seroni-ts-node.json
  bench/gcp/manifests/laravel-rust.json
  bench/gcp/manifests/laravel-go.json
)

echo "=== [6/6] Running pinned-CPU Linux ARM64 NVMe benchmarks (4, 2, 1 CPUs; 10s warmup) ==="
echo "--- 4 CPUs (2 rounds, 10s warmup, 8s measure) ---"
./bench/harness/bench-harness -skip-build \
  -app-cpus 0-3 -load-cpus 4-7 -db-cpus 8-12 -probe-cpus 13 \
  -rounds 2 -cold 0 -warmup 10s -duration 8s -settle 2s -launches 3 \
  -out /mnt/nvme/results/linux-4cpu \
  "${MANIFESTS[@]}"

echo "--- 2 CPUs (1 round, 10s warmup, 8s measure) ---"
./bench/harness/bench-harness -skip-build \
  -app-cpus 0-1 -load-cpus 4-7 -db-cpus 8-12 -probe-cpus 13 \
  -rounds 1 -cold 0 -warmup 10s -duration 8s -settle 2s -launches 3 \
  -out /mnt/nvme/results/linux-2cpu \
  "${MANIFESTS[@]}"

echo "--- 1 CPU (1 round, 10s warmup, 8s measure) ---"
./bench/harness/bench-harness -skip-build \
  -app-cpus 0 -load-cpus 4-7 -db-cpus 8-12 -probe-cpus 13 \
  -rounds 1 -cold 0 -warmup 10s -duration 8s -settle 2s -launches 3 \
  -out /mnt/nvme/results/linux-1cpu \
  "${MANIFESTS[@]}"

lscpu > /mnt/nvme/results/lscpu.txt
uname -a > /mnt/nvme/results/uname.txt
tar -czf /mnt/nvme/results.tar.gz -C /mnt/nvme/results .
echo "=== DONE! Packed /mnt/nvme/results.tar.gz ==="
ls -lh /mnt/nvme/results.tar.gz
