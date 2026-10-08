#!/usr/bin/env bash
# Fail when two Flyway migrations share a version.
#
# Flyway refuses to start with "Found more than one migration with version X", so a
# duplicate takes production down the moment it is deployed (2026-10-08: a migration was
# renamed to a new version and the old file stayed in git). Migrations are gitignored and
# force-added, so this looks at the tracked files: exactly what is built into the image.
# No database access.
set -euo pipefail

dir="src/main/resources/db/migration"

duplicates="$(git ls-files "$dir" | sed -nE 's#^.*/V([0-9._]+)__.*\.sql$#\1#p' | sort | uniq -d)"

if [ -n "$duplicates" ]; then
  echo "Two migration files share a version. Flyway will refuse to start:"
  for version in $duplicates; do
    git ls-files "$dir" | grep -E "/V${version}__" | sed 's/^/  /'
  done
  echo "Keep one file per version: delete the leftover copy, or give the new file the next free version."
  exit 1
fi

echo "Migration versions are unique ($(git ls-files "$dir" | grep -c '/V.*\.sql$') files)."
