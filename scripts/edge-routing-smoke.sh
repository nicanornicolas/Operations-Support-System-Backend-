#!/usr/bin/env bash
# Edge routing smoke test for the captive portal (see docs/EDGE_NGINX_CAPTIVE_PORTAL.md).
#
# Proves that /api/v1/* on every public host reaches the Spring API and not the
# Next.js frontend. Read-only: GET requests only, nothing is created or paid.
#
#   scripts/edge-routing-smoke.sh https://beesmartbedak.com https://api.beesmartbedak.com
#   scripts/edge-routing-smoke.sh http://127.0.0.1:8381          # backend directly
#
# Exit code 0 = every check passed, 1 = at least one failed.
#
# Signals used:
#   - Spring sets X-Request-Id on every response (common/web/RequestIdFilter.java).
#     Next.js never does, so a missing header means the request was swallowed.
#   - Content-Type must be application/json, never text/html.
#   - A plain http:// request may redirect, but only with 307/308. A 301/302
#     turns the portal's POST /hotspot/initiate into a GET in some browsers.

set -u

if [ "$#" -eq 0 ]; then
    echo "usage: $0 <base-url> [<base-url> ...]" >&2
    exit 2
fi

fail=0
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

pass() { printf '  PASS  %s\n' "$1"; }
bad()  { printf '  FAIL  %s\n' "$1"; fail=1; }

# check <label> <url> <expected status regex>
check() {
    local label=$1 url=$2 want=$3
    local code ctype rid
    code=$(curl -sS -o "$tmp/body" -D "$tmp/headers" -w '%{http_code}' --max-time 15 "$url" 2>"$tmp/err") || {
        bad "$label: curl failed ($(tr -d '\n' <"$tmp/err"))"
        return
    }
    ctype=$(grep -i '^content-type:' "$tmp/headers" | tail -1 | cut -d: -f2- | tr -d ' \r')
    rid=$(grep -i '^x-request-id:' "$tmp/headers" | tail -1 | cut -d: -f2- | tr -d ' \r')

    if [[ ! $code =~ ^($want)$ ]]; then
        bad "$label: HTTP $code, expected $want"
    elif [[ $ctype != application/json* ]]; then
        bad "$label: Content-Type '$ctype' (HTML here means nginx sent /api/v1 to Next.js)"
    elif [ -z "$rid" ]; then
        bad "$label: no X-Request-Id header, response did not come from the Spring API"
    else
        pass "$label: HTTP $code $ctype X-Request-Id=$rid"
    fi
}

for base in "$@"; do
    base=${base%/}
    echo "== $base"

    # 1. The catalog the captive portal renders. Must be JSON with a data array.
    check "GET /api/v1/hotspot/packages" "$base/api/v1/hotspot/packages" "200"
    if [ -s "$tmp/body" ] && ! grep -q '"data"' "$tmp/body"; then
        bad "GET /api/v1/hotspot/packages: body has no \"data\" field"
    fi

    # 2. A path no controller serves. Spring answers 401/403/404 JSON; a catch-all
    #    Next.js route or error_page answers HTML. This catches partial fixes that
    #    proxy only /api/v1/hotspot/ and leave the rest of /api/v1 on the frontend.
    check "GET /api/v1/__edge_probe (unknown path)" "$base/api/v1/__edge_probe" "401|403|404"

    # 3. Scheme redirect. Only meaningful when the base is https.
    if [[ $base == https://* ]]; then
        plain="http://${base#https://}/api/v1/hotspot/packages"
        rcode=$(curl -sS -o /dev/null -w '%{http_code}' --max-time 15 "$plain" 2>/dev/null || echo 000)
        case $rcode in
            200|307|308) pass "http:// scheme answers $rcode" ;;
            000)         pass "http:// scheme closed (no listener)" ;;
            301|302)     bad "http:// scheme answers $rcode; use 308 so POST bodies survive the redirect" ;;
            *)           bad "http:// scheme answers $rcode" ;;
        esac
    fi
done

if [ "$fail" -ne 0 ]; then
    echo "RESULT: FAIL"
    exit 1
fi
echo "RESULT: PASS"
