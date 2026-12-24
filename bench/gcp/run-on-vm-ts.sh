#!/usr/bin/env bash
set -euo pipefail

export DEBIAN_FRONTEND=noninteractive
LOG="/mnt/nvme/bench-run.log"

echo "=== [1/6] Mounting Local NVMe SSD ==="
NVME_DEV=""
for dev in /dev/disk/by-id/google-local-nvme-ssd-0 /dev/nvme0n1 /dev/nvme1n1; do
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
docker info --format 'Docker Root: {{.DockerRootDir}} | CPUs: {{.NCPU}} | Mem: {{.MemTotal}}'

echo "=== [3/6] Unpacking staging bundle onto Local NVMe ==="
tar --warning=no-unknown-keyword -xzf /tmp/gcp-bench-ts.tar.gz -C /mnt/nvme/work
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

echo "=== [5/6] Building the TypeScript images ==="
docker build -q -t seroni-bench-tools bench/docker/tools >/dev/null
for app in tarva-ts seroni-ts; do
  docker build -q -t "$app-bench:bun-aot" "bench/apps/$app/out/docker-bun-aot" >/dev/null
  docker build -q -t "$app-bench:node" "bench/apps/$app/out/docker-node" >/dev/null
done

MANIFESTS=(
  bench/gcp/manifests/tarva-ts-bun-aot.json
  bench/gcp/manifests/tarva-ts-node.json
  bench/gcp/manifests/seroni-ts-bun-aot.json
  bench/gcp/manifests/seroni-ts-node.json
)

echo "=== [6/6] Running pinned-CPU Linux NVMe benchmarks (4, 2, 1 CPUs; 10s warmup) ==="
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
