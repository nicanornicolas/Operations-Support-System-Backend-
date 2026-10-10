#!/usr/bin/env bash
# Wave 7, stage 7.4: one new RADIUS secret everywhere, stale nas rows removed.
#
# Run ON THE SERVER, as root, in the quiet window (before 06:00 EAT), AFTER the deploy that
# makes "Reprovision Router" update an existing RADIUS entry (MikrotikMaintenanceActionService):
#   sudo bash radius_7_4_rotate.sh               rotate
#   sudo MODE=verify bash radius_7_4_rotate.sh   after "Reprovision Router" on the live router
#   sudo MODE=back bash radius_7_4_rotate.sh     put the previous secret back everywhere
#
# Before 2026-10-10 the secret existed in three different values: FreeRADIUS and the routers
# used RADIUS_CLIENT_SECRET, RADIUS_SHARED_SECRET/RADIUS_NAS_SECRET held another one, and
# RADIUS_COA_DEFAULT_SECRET a third (so disconnects to routers without their own CoA secret
# could not be authenticated). After this script all of them hold the same new value, and the
# per-router CoA secrets are cleared so every router uses that one.
#
# What it does (rotate):
#   1. checks: FreeRADIUS running, the tunnel client block present, the app's
#      RADIUS_CLIENT_SECRET is the secret FreeRADIUS uses now, every key is in .env
#   2. saves .env, clients.conf, the nas rows and the per-router CoA secrets (root-only folder)
#   3. writes the new secret to .env and recreates ibs-api; checks the app has it
#   4. removes the stale nas rows, clears per-router CoA secrets
#   5. writes the new secret to clients.conf, checks it (freeradius -C), restarts FreeRADIUS
# From step 5 until you click "Reprovision Router" the live router's logins are refused, so
# have the router page open and step-up done before you start. Any failure puts everything
# back by itself. Secrets are never printed; only 8-character fingerprints.
set -u
APP_DIR=${APP_DIR:-/home/ibsadmin/ibs-api}
ENVF=$APP_DIR/.env
D=/etc/freeradius/3.0
CC=$D/clients.conf
BLOCK=mikrotik_wireguard_network
KEYS="RADIUS_CLIENT_SECRET RADIUS_SHARED_SECRET RADIUS_NAS_SECRET RADIUS_COA_DEFAULT_SECRET"
COA_DEVICES="38,55"
PG="docker exec -i ibs-postgres psql -U postgres -d ibsdb -X -At -v ON_ERROR_STOP=1"
SVC=freeradius
STATE=/root/ibs-radius-7.4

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
    # a crash loop: give it 30 s to come up before calling it failed
    [ "$i" -lt 6 ] || [ "$(docker inspect -f '{{.State.Running}}' ibs-api 2>/dev/null)" = "true" ] || return 1
  done
  return 1
}

back() {   # $1 = state folder
  local b=$1 old
  [ -f "$b/env" ] && [ -f "$b/clients.conf" ] || { echo "STOP: $b is incomplete"; return 1; }
  cp -p "$b/env" "$ENVF"
  cp -p "$b/clients.conf" "$CC"
  old=$(env_val RADIUS_CLIENT_SECRET "$b/env")
  [ -f "$b/coa_devices" ] && [ -s "$b/coa_devices" ] && \
    printf "update network_device set coa_secret = :'s' where id in (%s);\n" "$(cat "$b/coa_devices")" \
      | $PG -v s="$old" >/dev/null
  # the removed nas rows are not put back: they were stale (copy in $b/nas.copy)
  systemctl restart $SVC; sleep 3
  recreate_app || echo "WARNING: ibs-api did not report started after going back: docker logs --tail 50 ibs-api"
  echo "RESULT: previous secret back in .env, clients.conf and the per-router CoA secrets; FreeRADIUS $(systemctl is-active $SVC)."
  echo "If the live router was already reprovisioned with the new secret, click Reprovision Router again now."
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
  since=$(cat "$last/restarted_at")
  echo "FreeRADIUS restarted at $since (UTC)"
  echo "accounting per router since then (a router with the wrong secret sends none that are accepted):"
  echo "select '  '||nasipaddress||' sessions_updated='||count(*) from radacct where coalesce(acctupdatetime, acctstarttime) > timestamptz '$since' group by nasipaddress order by 1;" | $PG
  echo "select '  logins accepted='||count(*) filter (where reply ilike '%accept%')||' refused='||count(*) filter (where reply ilike '%reject%') from radpostauth where authdate > timestamptz '$since';" | $PG
  echo "  FreeRADIUS secret errors: $(journalctl -u $SVC --since "$(date -d "$since" '+%Y-%m-%d %H:%M:%S')" --no-pager 2>/dev/null | grep -ciE 'invalid (Request|Message)[- ]Authenticator|shared secret')"
  echo "  app CoA failures since restart: $(docker logs --since "$since" ibs-api 2>&1 | grep -cE 'CoA attempt [0-9]+ (timed out|failed)|Unexpected RADIUS dynamic')"
  exit 0
fi

# ---- rotate: checks, nothing changed yet ----
systemctl is-active --quiet $SVC || { echo "STOP: FreeRADIUS is not running now; fix that first"; exit 1; }
[ -f "$ENVF" ] || { echo "STOP: $ENVF not found (set APP_DIR=...)"; exit 1; }
OLD=$(cc_secret "$CC")
[ -n "$OLD" ] || { echo "STOP: no 'client $BLOCK' block with a secret in $CC"; exit 1; }
[ "$(app_fp RADIUS_CLIENT_SECRET)" = "$(fp "$OLD")" ] \
  || { echo "STOP: the app's RADIUS_CLIENT_SECRET is not the secret FreeRADIUS uses; nothing changed"; exit 1; }
for k in $KEYS; do
  grep -q "^$k=" "$ENVF" || { echo "STOP: $k is not in $ENVF (it comes from somewhere else: grep -rn $k $APP_DIR/*.yml); nothing changed"; exit 1; }
done
echo "before: freeradius=$(fp "$OLD") $(for k in $KEYS; do printf '%s=%s ' "$k" "$(app_fp $k)"; done)"
echo "routers with sessions in the last hour (click Reprovision Router on these):"
echo "select '  '||nasipaddress||' '||coalesce((select d.name from network_device d where d.ip_address = a.nasipaddress::text order by d.id limit 1),'?') from (select distinct nasipaddress from radacct where coalesce(acctupdatetime, acctstarttime) > now() - interval '1 hour') a;" | $PG

# ---- save ----
B=$STATE-$(date +%Y%m%d-%H%M%S)
mkdir -m 700 "$B"
cp -p "$ENVF" "$B/env"; cp -p "$CC" "$B/clients.conf"
echo "copy (select * from nas) to stdout;" | $PG > "$B/nas.copy" || { echo "STOP: could not save nas"; exit 2; }
echo "select coalesce(string_agg(id::text, ',' order by id), '') from network_device where id in ($COA_DEVICES) and coa_secret is not null;" | $PG > "$B/coa_devices"
NEW=$(openssl rand -hex 24)
( umask 077; printf %s "$NEW" > "$B/new.secret" )
echo "saved to $B; new secret fingerprint $(fp "$NEW")"

# ---- 3. app ----
for k in $KEYS; do sed -i -E "s|^$k=.*|$k=$NEW|" "$ENVF"; done
recreate_app || { echo "FAILED: ibs-api did not start with the new .env; going back"; back "$B"; exit 3; }
for k in $KEYS; do
  [ "$(app_fp $k)" = "$(fp "$NEW")" ] || { echo "FAILED: the app's $k is not the new secret after restart; going back"; back "$B"; exit 3; }
done
echo "app: all four keys hold the new secret"

# ---- 4. database ----
printf "begin;\ndelete from nas where nasname in ('192.168.88.1', '0.0.0.0');\nupdate network_device set coa_secret = null where id in (%s);\ncommit;\n" "$COA_DEVICES" | $PG >/dev/null \
  || { echo "FAILED: database step; going back"; back "$B"; exit 3; }
echo "database: nas rows left=$(echo "select count(*) from nas;" | $PG), per-router CoA secrets left=$(echo "select count(*) from network_device where coa_secret is not null;" | $PG)"

# ---- 5. FreeRADIUS ----
sed -i -E "/^[[:space:]]*client[[:space:]]*$BLOCK/,/^[[:space:]]*}/ s|^([[:space:]]*secret[[:space:]]*=[[:space:]]*).*|\1$NEW|" "$CC"
[ "$(fp "$(cc_secret "$CC")")" = "$(fp "$NEW")" ] || { echo "FAILED: clients.conf not updated; going back"; back "$B"; exit 3; }
if ! freeradius -C >"$B/fr-check" 2>&1; then
  echo "FAILED: the new clients.conf does not check; going back"; tail -5 "$B/fr-check"; back "$B"; exit 3
fi
date -u +%Y-%m-%dT%H:%M:%SZ > "$B/restarted_at"
systemctl restart $SVC; sleep 3
systemctl is-active --quiet $SVC || { echo "FAILED: FreeRADIUS did not start; going back"; back "$B"; exit 4; }
unset NEW OLD
echo "RESULT: FreeRADIUS running with the new secret."
echo "NOW: click Reprovision Router on each router listed above, then within 10 minutes:"
echo "     sudo MODE=verify bash $0"
