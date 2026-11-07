#!/usr/bin/env bash
# Fail when a migration that is new in this change is numbered below one that already exists.
#
# Flyway runs with out-of-order=false: a migration whose version sorts BEFORE a version the
# database has already applied is never run and stops the application at startup with
# "Detected resolved migration not applied to database" (2026-10-09 outage: two migrations
# were renumbered to 2026092905/906 while production was at 2026100903).
#
# Rule: every migration version that the base does not have must be higher than the highest
# version the base has. Looks at tracked files only (migrations are gitignored and
# force-added): exactly what is built into the image. No database access.
#
# Usage: check-new-migration-order.sh <base-ref>
set -euo pipefail

dir="src/main/resources/db/migration"
base="${1:-}"
if [ -z "$base" ] || printf '%s' "$base" | grep -qE '^0+$'; then
  echo "No usable base ref ('$base'); skipping new-migration order check."
  exit 0
fi
if ! git rev-parse --verify --quiet "$base^{commit}" >/dev/null; then
  echo "Base ref '$base' is not present locally; ensure actions/checkout uses fetch-depth: 0."
  exit 1
fi

versions_of() {   # prints "version<TAB>path" for each migration of a tree
  git ls-tree -r --name-only "$1" -- "$dir" | sed -nE 's#^(.*/V([0-9][0-9._]*)__.*\.sql)$#\2\t\1#p'
}

base_versions="$(versions_of "$base" | cut -f1 | sort -u)"
if [ -z "$base_versions" ]; then
  echo "The base has no migrations; nothing to compare."
  exit 0
fi
highest="$(printf '%s\n' "$base_versions" | sort -V | tail -1)"

status=0
while IFS=$'\t' read -r version path; do
  [ -n "$version" ] || continue
  # a here-string, not "printf | grep -q": grep -q stops reading at the first match, printf
  # then dies of SIGPIPE, and under pipefail the whole test reads as "not found", flagging
  # an existing migration as new (run #262, 2026-11-07, V2026100406)
  if grep -qxF "$version" <<<"$base_versions"; then
    continue                                   # this version already existed
  fi
  # new version: it must sort after the highest existing one
  if [ "$(printf '%s\n%s\n' "$highest" "$version" | sort -V | tail -1)" != "$version" ]; then
    echo "FAIL: new migration $path has version $version, below the latest existing version $highest."
    status=1
  fi
done < <(versions_of HEAD)

if [ "$status" -ne 0 ]; then
  echo "Flyway will refuse to start on any database already past $highest."
  echo "Give the new file the next free version above $highest. Never renumber downwards."
  exit 1
fi
echo "OK: every new migration is numbered above $highest."
