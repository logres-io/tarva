#!/usr/bin/env bash
# Measures only the TypeScript apps, on the same machines and with the same settings as the full runs
# (run-gcp-bench.sh, run-gcp-arm64.sh), and puts their figures into the results of the last full run.
#
#   GCP_PROJECT=... bench/gcp/run-gcp-ts.sh {arm64|amd64}
set -euo pipefail

PROJECT="${GCP_PROJECT:?set GCP_PROJECT to the Google Cloud project to run in}"
ARCH="${1:?arm64 or amd64}"
ZONE="europe-west2-a"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
case "$ARCH" in
  arm64) MACHINE=c4a-standard-16-lssd IMAGE=ubuntu-2404-lts-arm64 DISK=hyperdisk-balanced BUN=bun-linux-arm64 RESULTS="$ROOT/bench/results/gcp-linux-arm64-nvme" ;;
  amd64) MACHINE=c3-standard-22-lssd IMAGE=ubuntu-2404-lts-amd64 DISK=pd-balanced BUN=bun-linux-x64 RESULTS="$ROOT/bench/results/gcp-linux-nvme" ;;
  *) echo "arm64 or amd64" >&2; exit 2 ;;
esac
WORK="$(mktemp -d)"
STAGE="$WORK/stage"
VM="tarva-ts-$ARCH-$(date +%Y%m%d-%H%M%S)"
VM_CREATED=0

cleanup() {
  local rc=$?
  if [ "$VM_CREATED" = 1 ]; then
    echo "» Deleting $VM..."
    gcloud compute instances delete "$VM" --project="$PROJECT" --zone="$ZONE" --quiet || true
    if gcloud compute instances describe "$VM" --project="$PROJECT" --zone="$ZONE" --quiet >/dev/null 2>&1; then
      echo "WARNING: $VM still exists; it deletes itself 90 minutes after it was created" >&2
    fi
  fi
  rm -rf "$WORK"
  exit $rc
}
trap cleanup EXIT INT TERM

echo "» Building the apps and the harness for $ARCH..."
mkdir -p "$STAGE/bench/harness" "$STAGE/bench/docker" "$STAGE/bench/gcp"
(cd "$ROOT/bench/harness" && GOOS=linux GOARCH="$ARCH" CGO_ENABLED=0 go build -o "$STAGE/bench/harness/bench-harness" .)
cp -R "$ROOT/bench/harness/scripts" "$STAGE/bench/harness/scripts"
cp -R "$ROOT/bench/db" "$STAGE/bench/db"
cp -R "$ROOT/bench/docker/tools" "$STAGE/bench/docker/tools"
cp -R "$ROOT/bench/gcp/manifests" "$STAGE/bench/gcp/manifests"
for app in tarva-ts seroni-ts; do
  (cd "$ROOT/bench/apps/$app" && SKIP_DOCKER_BUILD=1 BUN_TARGET="$BUN" ./bench-build.sh docker-bun-aot && SKIP_DOCKER_BUILD=1 ./bench-build.sh docker-node)
  mkdir -p "$STAGE/bench/apps/$app/out"
  cp -Rp "$ROOT/bench/apps/$app/out/docker-bun-aot" "$ROOT/bench/apps/$app/out/docker-node" "$STAGE/bench/apps/$app/out/"
done
COPYFILE_DISABLE=1 tar -czf "$WORK/gcp-bench-ts.tar.gz" -C "$STAGE" .
[ "${STAGE_ONLY:-0}" = 1 ] && exit 0

echo "» Creating $VM ($MACHINE)..."
VM_CREATED=1
gcloud compute instances create "$VM" --project="$PROJECT" --zone="$ZONE" --machine-type="$MACHINE" \
  --image-family="$IMAGE" --image-project=ubuntu-os-cloud --boot-disk-size=40GB --boot-disk-type="$DISK" \
  --max-run-duration=90m --instance-termination-action=DELETE --quiet
for _ in $(seq 1 30); do
  gcloud compute ssh "$VM" --project="$PROJECT" --zone="$ZONE" --quiet --command=true >/dev/null 2>&1 && break
  sleep 3
done
gcloud compute scp --project="$PROJECT" --zone="$ZONE" --quiet \
  "$WORK/gcp-bench-ts.tar.gz" "$ROOT/bench/gcp/run-on-vm-ts.sh" "$VM:/tmp/"
gcloud compute ssh "$VM" --project="$PROJECT" --zone="$ZONE" --quiet --command="sudo bash /tmp/run-on-vm-ts.sh"
gcloud compute scp --project="$PROJECT" --zone="$ZONE" --quiet "$VM:/mnt/nvme/results.tar.gz" "$WORK/results.tar.gz"
rm -rf "$RESULTS/typescript"
mkdir -p "$RESULTS/typescript"
tar -xzf "$WORK/results.tar.gz" -C "$RESULTS/typescript"
echo "✓ Results saved to $RESULTS/typescript"
