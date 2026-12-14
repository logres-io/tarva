#!/usr/bin/env bash
# Splits the Seroni monorepo subtrees (`java/`, `typescript/`, `cli/`) into standalone
# branches or pushes them to dedicated read-only mirror repositories using `splitsh-lite`
# (falling back to `git subtree split` when `splitsh-lite` is not installed).
#
# Usage:
#   scripts/split.sh --dry-run                 # create/update local split/* refs only
#   scripts/split.sh --push                    # push to SERONI_JAVA_REMOTE / TS / CLI
#
# Environment variables for --push:
#   SERONI_JAVA_REMOTE=git@github.com:<org>/seroni-java.git
#   SERONI_TS_REMOTE=git@github.com:<org>/seroni-ts.git
#   SERONI_CLI_REMOTE=git@github.com:<org>/seroni-cli.git
#   SPLIT_BRANCH=main
set -euo pipefail

MODE="${1:---dry-run}"
BRANCH="${SPLIT_BRANCH:-main}"

cd "$(dirname "$0")/.."

split_prefix() {
  local prefix="$1"
  local name="$2"
  local remote="${3:-}"
  local ref="refs/heads/split/${name}"

  echo "==> Splitting ${prefix}/ -> ${ref}"
  if command -v splitsh-lite >/dev/null 2>&1; then
    local sha
    sha="$(splitsh-lite --prefix="${prefix}" --target="${ref}")"
    echo "    splitsh-lite commit: ${sha}"
  else
    git subtree split --prefix="${prefix}" -b "split/${name}" >/dev/null
    echo "    git subtree commit:  $(git rev-parse "${ref}")"
  fi

  if [[ "${MODE}" == "--push" ]]; then
    if [[ -z "${remote}" ]]; then
      echo "    SKIP push (${name}: remote env var not set)"
      return 0
    fi
    echo "    Pushing ${ref} -> ${remote} (${BRANCH})"
    git push -f "${remote}" "${ref}:refs/heads/${BRANCH}"
  fi
}

split_prefix "java"       "java" "${SERONI_JAVA_REMOTE:-}"
split_prefix "typescript" "ts"   "${SERONI_TS_REMOTE:-}"
split_prefix "cli"        "cli"  "${SERONI_CLI_REMOTE:-}"

echo "Done (${MODE})."
