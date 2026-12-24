#!/usr/bin/env bash
# Packs every @tarvajs package as version $1 into folder $2, in the order to publish them.
# order.txt lists the archives. The package.json files are put back afterwards.
set -euo pipefail
version="$1"
mkdir -p "$2"
out="$(cd "$2" && pwd)"
cd "$(dirname "$0")/.."
packages=(core database testing runtime-node runtime-bun runtime async security console ui)

saved="$(mktemp -d)"
restore() {
  for name in "${packages[@]}"; do
    if [ -f "$saved/$name.json" ]; then cp "$saved/$name.json" "packages/$name/package.json"; fi
    rm -f "packages/$name/LICENSE"
  done
  rm -rf "${saved:?}"
}
trap restore EXIT

pnpm run typecheck
for name in "${packages[@]}"; do
  cp "packages/$name/package.json" "$saved/$name.json"
  cp ../LICENSE "packages/$name/LICENSE"
  (cd "packages/$name" && npm pkg set "version=$version")
done
: > "$out/order.txt"
for name in "${packages[@]}"; do
  (cd "packages/$name" && pnpm pack --pack-destination "$out" > /dev/null)
  echo "tarvajs-$name-$version.tgz" >> "$out/order.txt"
done
