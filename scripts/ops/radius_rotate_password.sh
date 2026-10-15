#!/usr/bin/env bash
# Rotate the shared RADIUS secret: FreeRADIUS, the app, and then EVERY router.
# Runbook: scripts/ops/RADIUS_PASSWORD_ROTATION.md (read it first).
#
# Run ON THE SERVER, as root, before 06:00 EAT:
#   sudo bash radius_rotate_password.sh               rotate
#   sudo MODE=verify bash radius_rotate_password.sh   after "Reprovision every out-of-date router"; repeat until clean
#   sudo MODE=back bash radius_rotate_password.sh     put the previous secret back everywhere
#
# Replaces radius_7_4_rotate.sh (the one-off of 2026-10-11), and fixes what it missed:
#   - it listed only routers with sessions in the last hour, so routers linked but not yet live
#     (BEESMART C - WESTLANDS, Beesmart C Consolata) kept the old secret and every sign-in from them
#     was refused for days. This script lists every router the system knows, and verify lists every
#     router whose recorded secret is not the new one (the app records it on ZTP and Reprovision).
#   - its verify looked for secret errors in the system journal; FreeRADIUS writes them to
#     /var/log/freeradius/radius.log, so it always reported 0. This script reads the file.
# Secrets are never printed; only 8-character fingerprints (sha256, first 8 hex digits: the same
# value the dashboard and the app record).
set -u
APP_DIR=${APP_DIR:-/home/ibsadmin/ibs-api}
ENVF=$APP_DIR/.env
D=/etc/freeradius/3.0
CC=$D/clients.conf
RLOG=${RLOG:-/var/log/freeradius/radius.log}
BLOCK=mikrotik_wireguard_network
KEYS="RADIUS_CLIENT_SECRET RADIUS_SHARED_SECRET RADIUS_NAS_SECRET RADIUS_COA_DEFAULT_SECRET"
PG="docker exec -i ibs-postgres psql -U postgres -d ibsdb -X -At -v ON_ERROR_STOP=1"
SVC=freeradius
STATE=/root/ibs-radius-rotation

fp() { printf %s "$1" | sha256sum | cut -c1-8; }
env_val() { grep -m1 "^$1=" "$2" | cut -d= -f2- | sed -E 's/^"(.*)"$/\1/; s/^'"'"'(.*)'"'"'$/\1/'; }
cc_secret() { sed -n "/^[[:space:]]*client[[:space:]]*$BLOCK/,/^[[:space:]]*}/p" "$1" \
  | grep -m1 -E '^[[:space:]]*secret[[:space:]]*=' | sed -E 's/^[[:space:]]*secret[[:space:]]*=[[:space:]]*//; s/^"//; s/"[[:space:]]*$//'; }
app_fp() { fp "$(docker exec ibs-api printenv "$1" 2>/dev/null)"; }

recreate_app() {
  local t0; t0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  (cd "$APP_DIR" && docker compose up -d ibs-api >/dev/null 2>&1) || return 1
  local i
  for i in $(seq 1 72); do   # up to 6 minutes
    sleep 5
    docker logs --since "$t0" ibs-api 2>&1 | grep -qE "Started [A-Za-z]+ in " && return 0
    [ "$i" -lt 6 ] || [ "$(docker inspect -f '{{.State.Running}}' ibs-api 2>/dev/null)" = "true" ] || return 1
  done
  return 1
}

routers_not_on() {   # $1 = fingerprint the routers should hold
  echo "select '  '||rpad(coalesce(name,'?'), 32)||' '||rpad(coalesce(vpn_ip, ip_address, '?'), 16)||' '||
               case when radius_secret_fp is null then 'not recorded' else 'old ('||radius_secret_fp||')' end||
               case when coalesce(authentication_status,'') <> 'AUTHENTICATED' then '   <- the system cannot log in: fix by hand' else '' end
        from network_routers
        where coalesce(node_status,'') <> 'RETIRED' and coalesce(router_role,'') <> 'CPE'
          and radius_secret_fp is distinct from '$1'
        order by name;" | $PG
}

secret_errors_since() {   # $1 = UTC timestamp; prints "<count> <client address>" per router
  [ -r "$RLOG" ] || { echo "  (cannot read $RLOG)"; return; }
  awk -v since="$(date -d "$1" +%s)" '
    /Shared secret is incorrect|invalid Message-Authenticator|Invalid Request Authenticator/ {
      cmd = "date -d \"" $1" "$2" "$3" "$4" "$5 "\" +%s"; cmd | getline t; close(cmd)
      if (t >= since && match($0, /from [0-9.]+/)) { ip = substr($0, RSTART+5, RLENGTH-5); n[ip]++ }
    }
    END { for (ip in n) printf "  %d refused from %s\n", n[ip], ip }' "$RLOG"
}

back() {   # $1 = state folder
  local b=$1
  [ -f "$b/env" ] && [ -f "$b/clients.conf" ] || { echo "STOP: $b is incomplete"; return 1; }
  cp -p "$b/env" "$ENVF"
  cp -p "$b/clients.conf" "$CC"
  systemctl restart $SVC; sleep 3
  recreate_app || echo "WARNING: ibs-api did not report started after going back: docker logs --tail 50 ibs-api"
  echo "RESULT: previous secret back in .env and clients.conf; FreeRADIUS $(systemctl is-active $SVC)."
  echo "Routers already given the new secret refuse sign-ins again: in the dashboard, Router Monitoring,"
  echo "use 'Reprovision every out-of-date router' once more (it now gives them the previous secret)."
}

[ "$(id -u)" = "0" ] || { echo "STOP: run with sudo"; exit 1; }
MODE=${MODE:-rotate}

if [ "$MODE" = "back" ]; then
  last=$(ls -td $STATE-* 2>/dev/null | head -1)
  [ -n "$last" ] || { echo "STOP: nothing saved ($STATE-*)"; exit 1; }
  back "$last"; exit $?
fi

if [ "$MODE" = "verify" ]; then
  last=$(ls -td $STATE-* 2>/dev/null | head -1)
  [ -n "$last" ] && [ -f "$last/restarted_at" ] || { echo "STOP: no rotation found to verify"; exit 1; }
  since=$(cat "$last/restarted_at"); newfp=$(cat "$last/new.fp")
  echo "FreeRADIUS restarted with secret $newfp at $since (UTC)"
  echo "1. routers NOT yet given the new secret (each refuses every sign-in until it is):"
  out=$(routers_not_on "$newfp"); [ -n "$out" ] && echo "$out" || echo "  none"
  echo "2. sign-ins refused for a wrong secret since the restart, per router address:"
  out=$(secret_errors_since "$since"); [ -n "$out" ] && echo "$out" || echo "  none"
  echo "3. sign-ins since the restart:"
  echo "select '  accepted='||count(*) filter (where reply ilike '%accept%')||' refused='||count(*) filter (where reply ilike '%reject%') from radpostauth where authdate > timestamptz '$since';" | $PG
  echo "DONE when 1 and 2 both say none. A router in 1 marked 'cannot log in' needs its login fixed, then Reprovision."
  exit 0
fi

# ---- rotate: checks, nothing changed yet ----
systemctl is-active --quiet $SVC || { echo "STOP: FreeRADIUS is not running now; fix that first"; exit 1; }
[ -f "$ENVF" ] || { echo "STOP: $ENVF not found (set APP_DIR=...)"; exit 1; }
OLD=$(cc_secret "$CC")
[ -n "$OLD" ] || { echo "STOP: no 'client $BLOCK' block with a secret in $CC"; exit 1; }
for k in $KEYS; do
  grep -q "^$k=" "$ENVF" || { echo "STOP: $k is not in $ENVF; nothing changed"; exit 1; }
  [ "$(app_fp $k)" = "$(fp "$OLD")" ] || { echo "STOP: the app's $k is not the secret FreeRADIUS uses; settle that first; nothing changed"; exit 1; }
done
echo "now: every key and FreeRADIUS hold $(fp "$OLD")"
echo "every router the system knows (all of them get the new secret, live or not):"
routers_not_on "nothing-matches"

# ---- save ----
B=$STATE-$(date +%Y%m%d-%H%M%S)
mkdir -m 700 "$B"
cp -p "$ENVF" "$B/env"; cp -p "$CC" "$B/clients.conf"
NEW=$(openssl rand -hex 24)
( umask 077; printf %s "$NEW" > "$B/new.secret" ); fp "$NEW" > "$B/new.fp"
echo "saved to $B; new secret $(fp "$NEW")"

# ---- app ----
for k in $KEYS; do sed -i -E "s|^$k=.*|$k=$NEW|" "$ENVF"; done
recreate_app || { echo "FAILED: ibs-api did not start with the new .env; going back"; back "$B"; exit 3; }
for k in $KEYS; do
  [ "$(app_fp $k)" = "$(fp "$NEW")" ] || { echo "FAILED: the app's $k is not the new secret after restart; going back"; back "$B"; exit 3; }
done
echo "app: all four keys hold the new secret"

# ---- FreeRADIUS ----
sed -i -E "/^[[:space:]]*client[[:space:]]*$BLOCK/,/^[[:space:]]*}/ s|^([[:space:]]*secret[[:space:]]*=[[:space:]]*).*|\1$NEW|" "$CC"
[ "$(fp "$(cc_secret "$CC")")" = "$(fp "$NEW")" ] || { echo "FAILED: clients.conf not updated; going back"; back "$B"; exit 3; }
if ! freeradius -C >"$B/fr-check" 2>&1; then
  echo "FAILED: the new clients.conf does not check; going back"; tail -5 "$B/fr-check"; back "$B"; exit 3
fi
date -u +%Y-%m-%dT%H:%M:%SZ > "$B/restarted_at"
systemctl restart $SVC; sleep 3
systemctl is-active --quiet $SVC || { echo "FAILED: FreeRADIUS did not start; going back"; back "$B"; exit 4; }
unset NEW OLD
echo "RESULT: FreeRADIUS running with the new secret. From now until each router is reprovisioned,"
echo "        that router refuses every sign-in."
echo "NOW:  dashboard > Router Monitoring > RADIUS password > 'Reprovision every out-of-date router'"
echo "      (step-up needed), then within 10 minutes: sudo MODE=verify bash $0"
