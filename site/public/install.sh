#!/usr/bin/env sh
# Seroni CLI installer — https://seroni.logres.io
# Usage: curl -fsSL https://seroni.logres.io/install.sh | sh
# Optional env vars:
#   SERONI_VERSION=v0.1.0        Pin a specific release tag (default: latest)
#   SERONI_INSTALL_DIR=/usr/local/bin  Override install directory

set -eu

REPO="logres-io/seroni"
VERSION="${SERONI_VERSION:-latest}"

uname_s=$(uname -s | tr '[:upper:]' '[:lower:]')
uname_m=$(uname -m)

case "$uname_s" in
  darwin) OS="darwin" ;;
  linux)  OS="linux" ;;
  *)
    echo "Unsupported OS: $uname_s" >&2
    echo "For Windows, run: irm https://seroni.logres.io/install.ps1 | iex" >&2
    exit 1
    ;;
esac

case "$uname_m" in
  x86_64|amd64)  ARCH="amd64" ;;
  arm64|aarch64) ARCH="arm64" ;;
  *)
    echo "Unsupported architecture: $uname_m" >&2
    exit 1
    ;;
esac

ARCHIVE="seroni_${OS}_${ARCH}.tar.gz"
if [ "$VERSION" = "latest" ]; then
  BASE_URL="https://github.com/${REPO}/releases/latest/download"
else
  BASE_URL="https://github.com/${REPO}/releases/download/${VERSION}"
fi

TMP_DIR=$(mktemp -d)
trap 'rm -rf "$TMP_DIR"' EXIT INT TERM

echo "Downloading seroni (${OS}/${ARCH}) from ${BASE_URL}/${ARCHIVE}..."
curl -fsSL "${BASE_URL}/${ARCHIVE}" -o "${TMP_DIR}/${ARCHIVE}"
curl -fsSL "${BASE_URL}/checksums.txt" -o "${TMP_DIR}/checksums.txt"

EXPECTED=$(awk -v f="$ARCHIVE" '$2 == f || $2 == "*"f { print $1; exit }' "${TMP_DIR}/checksums.txt")
if [ -n "$EXPECTED" ]; then
  if command -v sha256sum >/dev/null 2>&1; then
    ACTUAL=$(sha256sum "${TMP_DIR}/${ARCHIVE}" | awk '{print $1}')
  elif command -v shasum >/dev/null 2>&1; then
    ACTUAL=$(shasum -a 256 "${TMP_DIR}/${ARCHIVE}" | awk '{print $1}')
  else
    ACTUAL=""
  fi
  if [ -n "$ACTUAL" ] && [ "$ACTUAL" != "$EXPECTED" ]; then
    echo "Checksum verification failed for ${ARCHIVE}!" >&2
    echo "  Expected: ${EXPECTED}" >&2
    echo "  Actual:   ${ACTUAL}" >&2
    exit 1
  fi
  echo "Verified SHA-256 checksum."
fi

tar -xzf "${TMP_DIR}/${ARCHIVE}" -C "${TMP_DIR}"

if [ -n "${SERONI_INSTALL_DIR:-}" ]; then
  INSTALL_DIR="$SERONI_INSTALL_DIR"
elif [ -w "/usr/local/bin" ]; then
  INSTALL_DIR="/usr/local/bin"
else
  INSTALL_DIR="${HOME}/.local/bin"
fi

mkdir -p "$INSTALL_DIR"
install -m 755 "${TMP_DIR}/seroni" "${INSTALL_DIR}/seroni"

echo ""
echo "Installed seroni to ${INSTALL_DIR}/seroni"
"${INSTALL_DIR}/seroni" version

case ":${PATH}:" in
  *":${INSTALL_DIR}:"*) ;;
  *)
    echo ""
    echo "Add ${INSTALL_DIR} to your PATH:"
    echo "  export PATH=\"${INSTALL_DIR}:\$PATH\""
    ;;
esac
