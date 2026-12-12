#!/usr/bin/env bash
# Reads a list of endpoints as several callers twice, with row security ON and OFF for the
# given tables, and reports every answer that differs. A wave may only be released when
# this reports no real difference (rule since 2026-10-08, when a view over a secured table
# came back empty on production and the rehearsal had nothing to compare against).
#
# REHEARSAL COPY ONLY. Needs: the application running on :8381 as ibs_app with
# JWT_SECRET=$TEST_JWT, and the local postgres container.
#
#   TEST_JWT=<secret> compare_reads.sh <wave.sql> <endpoints.txt> "<table> <table> ..."
#
# <wave.sql>       the wave script (re-applied at the end, so the copy is left secured)
# <endpoints.txt>  one path per line, relative to /api/v1 (lines starting with # ignored)
set -euo pipefail
wave="$1"; endpoints="$2"; tables="$3"
here="$(cd "$(dirname "$0")" && pwd)"
api="${API:-http://127.0.0.1:8381/api/v1}"
db="${DB:-ibsdb_rehearsal}"
psql_() { docker exec -i ibs-postgres psql -U ibsuser -d "$db" -X -At "$@"; }
out="$(mktemp -d)"

read -r A B <<< "$(psql_ -c "select string_agg(code, ' ' order by code) from (select code from companies where is_active order by code limit 2) c")"
sa=$(python3 "$here/mint_token.py" rehearsal-sysadmin SYSADMIN)
callers=("sysadmin_all|$sa|" "sysadmin_in_$B|$sa|$B" "admin_$A|$(python3 "$here/mint_token.py" admin-a 01 "$A")|" \
         "admin_$B|$(python3 "$here/mint_token.py" admin-b 01 "$B")|" "finance_$B|$(python3 "$here/mint_token.py" fin-b 03 "$B")|")

snapshot() {
  mkdir -p "$1"; local i=0
  while IFS= read -r ep; do
    [ -z "$ep" ] && continue; case "$ep" in \#*) continue;; esac
    i=$((i+1))
    for who in "${callers[@]}"; do
      IFS='|' read -r name tok ctx <<< "$who"
      if [ -n "$ctx" ]; then curl -s -m 60 "$api$ep" -H "Authorization: Bearer $tok" -H "X-Company-Context: $ctx"
      else curl -s -m 60 "$api$ep" -H "Authorization: Bearer $tok"; fi \
        > "$1/$(printf %02d "$i")__${name}.json" || true
    done
  done < "$endpoints"
}

snapshot "$out/on"
for t in $tables; do psql_ -c "call app.unsecure_tenant_table('$t')" >/dev/null; done
snapshot "$out/off"
psql_ < "$wave" >/dev/null 2>&1
echo "tables secured again: $(psql_ -c "select count(*) from pg_class where relname = any(string_to_array('$tables',' ')) and relrowsecurity and relforcerowsecurity") of $(echo $tables | wc -w)"

ENDPOINTS="$endpoints" OUT="$out" python3 - <<'PY'
import glob, json, os
out = os.environ["OUT"]
eps = [l.strip() for l in open(os.environ["ENDPOINTS"]) if l.strip() and not l.startswith("#")]
# not part of the answer: when it was produced, the request id, and values that count down
# with the clock between the two readings (override with VOLATILE="a b c")
VOLATILE = set(os.environ.get("VOLATILE", "timestamp requestId generatedAt asOf serverTime durationSeconds").split())
def norm(x):
    # row order is not part of the answer; ids generated on every call are not either
    if isinstance(x, dict):
        return {k: norm(v) for k, v in sorted(x.items())
                if k not in VOLATILE and not (k == "routerId" and isinstance(v, str) and len(v) == 36)}
    if isinstance(x, list):
        return sorted((norm(v) for v in x), key=lambda v: json.dumps(v, sort_keys=True))
    return x
bad = n = empty = 0
for f in sorted(glob.glob(out + "/on/*.json")):
    n += 1
    a, b = open(f).read(), open(f.replace("/on/", "/off/")).read()
    name = os.path.basename(f)[:-5]
    ep = eps[int(name[:2]) - 1]
    if not a.strip(): empty += 1
    try:
        same = norm(json.loads(a)) == norm(json.loads(b))
    except Exception:
        same = a == b          # not JSON (an error page): compare as text
    if not same:
        bad += 1
        print(f"DIFFERENT  {name.split('__')[1]:28} {ep}   on={len(a)}b off={len(b)}b")
print(f"answers compared: {n} | real differences: {bad} | empty answers: {empty}")
print("first caller's answer per endpoint (to see that the endpoint answered at all):")
for i, ep in enumerate(eps, 1):
    f = sorted(glob.glob(f"{out}/on/{i:02d}__*.json"))[0]
    print(f"  {ep[:60]:60} {os.path.getsize(f):>7}b  {open(f).read()[:60]!r}")
PY
echo "answers kept in $out"
