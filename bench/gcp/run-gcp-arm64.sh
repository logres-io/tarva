#!/usr/bin/env bash
set -euo pipefail

PROJECT="${GCP_PROJECT:?set GCP_PROJECT to the Google Cloud project to run in}"
ZONE="europe-west2-a"
MACHINE="c4a-standard-16-lssd"
VM_NAME="tarva-seroni-arm64-$(date +%Y%m%d-%H%M%S)"
STAGE_TAR="/tmp/gcp-bench-stage-arm64.tar.gz"
RESULTS_DIR="$(cd "$(dirname "$0")/../.." && pwd)/bench/results/gcp-linux-arm64-nvme"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

if [ ! -f "$STAGE_TAR" ]; then
  echo "Missing $STAGE_TAR — run $SCRIPT_DIR/prepare-stage-arm64.sh first." >&2
  exit 1
fi

VM_CREATED=0
cleanup() {
  local rc=$?
  if [ "$VM_CREATED" = "1" ]; then
    echo "» Deleting ephemeral ARM64 VM $VM_NAME in $ZONE ($PROJECT)..."
    gcloud compute instances delete "$VM_NAME" --project="$PROJECT" --zone="$ZONE" --quiet || true
    echo "» Verifying $VM_NAME is deleted..."
    if gcloud compute instances describe "$VM_NAME" --project="$PROJECT" --zone="$ZONE" --quiet >/dev/null 2>&1; then
      gcloud compute instances delete "$VM_NAME" --project="$PROJECT" --zone="$ZONE" --quiet || true
    else
      echo "✓ Confirmed: $VM_NAME is completely deleted."
    fi
  fi
  exit $rc
}
trap cleanup EXIT INT TERM

echo "» Creating ephemeral ARM64 Axion VM $VM_NAME ($MACHINE, 130m hard auto-delete failsafe)..."
gcloud compute instances create "$VM_NAME" \
  --project="$PROJECT" \
  --zone="$ZONE" \
  --machine-type="$MACHINE" \
  --image-family=ubuntu-2404-lts-arm64 \
  --image-project=ubuntu-os-cloud \
  --boot-disk-size=40GB \
  --boot-disk-type=hyperdisk-balanced \
  --max-run-duration=130m \
  --instance-termination-action=DELETE \
  --quiet
VM_CREATED=1

echo "» Waiting for SSH on $VM_NAME..."
for i in $(seq 1 30); do
  if gcloud compute ssh "$VM_NAME" --project="$PROJECT" --zone="$ZONE" --quiet --command="true" >/dev/null 2>&1; then
    break
  fi
  sleep 3
done

echo "» Uploading ARM64 staging bundle ($STAGE_TAR) and runner script..."
gcloud compute scp --project="$PROJECT" --zone="$ZONE" --quiet \
  "$STAGE_TAR" "$SCRIPT_DIR/run-on-vm-arm64.sh" "${VM_NAME}:/tmp/"

echo "» Executing 12-framework benchmark suite on $VM_NAME (Google Axion ARM64 Neoverse V2 + Local NVMe SSD)..."
gcloud compute ssh "$VM_NAME" --project="$PROJECT" --zone="$ZONE" --quiet \
  --command="sudo bash /tmp/run-on-vm-arm64.sh"

echo "» Downloading ARM64 results to $RESULTS_DIR..."
rm -rf "$RESULTS_DIR"
mkdir -p "$RESULTS_DIR"
gcloud compute scp --project="$PROJECT" --zone="$ZONE" --quiet \
  "${VM_NAME}:/mnt/nvme/results.tar.gz" "$RESULTS_DIR/results.tar.gz"
tar -xzf "$RESULTS_DIR/results.tar.gz" -C "$RESULTS_DIR"
rm -f "$RESULTS_DIR/results.tar.gz"
echo "✓ ARM64 results saved to $RESULTS_DIR"
