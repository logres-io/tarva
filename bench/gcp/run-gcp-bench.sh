#!/usr/bin/env bash
set -euo pipefail

PROJECT="${GCP_PROJECT:?set GCP_PROJECT to the Google Cloud project to run in}"
ZONE="europe-west2-a"
MACHINE="c3-standard-22-lssd"
VM_NAME="tarva-seroni-bench-$(date +%Y%m%d-%H%M%S)"
STAGE_TAR="/tmp/gcp-bench-stage.tar.gz"
RESULTS_DIR="$(cd "$(dirname "$0")/../.." && pwd)/bench/results/gcp-linux-nvme"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

if [ ! -f "$STAGE_TAR" ]; then
  echo "Missing $STAGE_TAR — run $SCRIPT_DIR/prepare-stage.sh first." >&2
  exit 1
fi

VM_CREATED=0
cleanup() {
  local rc=$?
  if [ "$VM_CREATED" = "1" ]; then
    echo "» Deleting ephemeral VM $VM_NAME in $ZONE ($PROJECT)..."
    gcloud compute instances delete "$VM_NAME" \
      --project="$PROJECT" \
      --zone="$ZONE" \
      --quiet || true
    echo "» Verifying $VM_NAME is deleted..."
    if gcloud compute instances describe "$VM_NAME" --project="$PROJECT" --zone="$ZONE" --quiet >/dev/null 2>&1; then
      echo "WARNING: $VM_NAME still exists — retrying delete!" >&2
      gcloud compute instances delete "$VM_NAME" --project="$PROJECT" --zone="$ZONE" --quiet || true
    else
      echo "✓ Confirmed: $VM_NAME is completely deleted."
    fi
  fi
  exit $rc
}
trap cleanup EXIT INT TERM

echo "» Creating ephemeral VM $VM_NAME ($MACHINE, 180m hard auto-delete failsafe)..."
gcloud compute instances create "$VM_NAME" \
  --project="$PROJECT" \
  --zone="$ZONE" \
  --machine-type="$MACHINE" \
  --image-family=ubuntu-2404-lts-amd64 \
  --image-project=ubuntu-os-cloud \
  --boot-disk-size=40GB \
  --boot-disk-type=pd-balanced \
  --max-run-duration=180m \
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

echo "» Uploading staging bundle ($STAGE_TAR) and runner script..."
gcloud compute scp --project="$PROJECT" --zone="$ZONE" --quiet \
  "$STAGE_TAR" "$SCRIPT_DIR/run-on-vm.sh" "${VM_NAME}:/tmp/"

echo "» Executing benchmark suite on $VM_NAME (Intel Xeon Sapphire Rapids + Local NVMe SSD)..."
gcloud compute ssh "$VM_NAME" --project="$PROJECT" --zone="$ZONE" --quiet \
  --command="sudo bash /tmp/run-on-vm.sh"

echo "» Downloading results to $RESULTS_DIR..."
rm -rf "$RESULTS_DIR"
mkdir -p "$RESULTS_DIR"
gcloud compute scp --project="$PROJECT" --zone="$ZONE" --quiet \
  "${VM_NAME}:/mnt/nvme/results.tar.gz" "$RESULTS_DIR/results.tar.gz"
tar -xzf "$RESULTS_DIR/results.tar.gz" -C "$RESULTS_DIR"
rm -f "$RESULTS_DIR/results.tar.gz"
echo "✓ Results saved to $RESULTS_DIR"
# EXIT trap now deletes the VM immediately!
