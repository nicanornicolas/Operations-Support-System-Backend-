#!/usr/bin/env bash
# RB-6.1 — fail when an already-applied Flyway migration is modified or deleted.
#
# Flyway runs with validate-on-migrate=true, so changing a tracked migration's bytes
# breaks deployment (the 2026-10-03 outage was exactly this). Migrations are
# gitignored and force-added, so git ls-tree / rev-parse operate on the tracked
# blobs — the guard sees exactly what deploys. No database access.
#
# Usage: check-immutable-migrations.sh <base-ref>
set -euo pipefail

base="${1:-}"

if [ -z "$base" ] || printf '%s' "$base" | grep -qE '^0+$'; then
  echo "No usable base ref ('$base'); skipping immutable-migration check."
  exit 0
fi

if ! git rev-parse --verify --quiet "$base^{commit}" >/dev/null; then
  echo "Base ref '$base' is not present locally; ensure actions/checkout uses fetch-depth: 0."
  exit 1
fi

status=0

while IFS= read -r path; do
  [ -n "$path" ] || continue
  base_hash="$(git rev-parse "${base}:${path}" 2>/dev/null || true)"
  head_hash="$(git rev-parse "HEAD:${path}" 2>/dev/null || true)"

  if [ -z "$base_hash" ]; then
    continue
  fi
  if [ "$base_hash" != "$head_hash" ]; then
    if [ -z "$head_hash" ]; then
      echo "FAIL: applied migration deleted: $path"
    else
      echo "FAIL: applied migration modified: $path"
    fi
    status=1
  fi
done < <(git ls-tree -r --name-only "$base" -- src/main/resources/db/migration | grep -E '\.sql$' || true)

if [ "$status" -eq 0 ]; then
  echo "OK: no applied migration was modified or deleted."
fi

exit "$status"
