#!/usr/bin/env bash
# Wave 7, stage 7.1: FreeRADIUS logs in to the database as ibs_radius instead of postgres.
#
# Run ON THE SERVER, as root, in the quiet window (before 06:00 EAT), AFTER the deploy that
# contains V2026101005:
#   sudo bash radius_7_1_switch.sh            switch to ibs_radius
#   sudo MODE=back bash radius_7_1_switch.sh  go back to the previous configuration
#
# What it does (switch):
#   1. checks V2026101005 is applied and FreeRADIUS is running
#   2. gives ibs_radius a new random password (never printed) and checks it logs in
#   3. keeps a copy of the FreeRADIUS sql module, writes login/password for ibs_radius
#   4. checks the configuration (freeradius -C) BEFORE restarting; restores the copy if bad
#   5. restarts FreeRADIUS and checks it is up and connected as ibs_radius
# If any check after the restart fails, it puts the copy back and restarts again.
set -u
D=/etc/freeradius/3.0
# the file FreeRADIUS actually loads (mods-enabled/sql is normally a link to mods-available/sql)
F=$(readlink -f $D/mods-enabled/sql)
PG="docker exec ibs-postgres psql -U postgres -d ibsdb -X -At"
SVC=freeradius

[ "$(id -u)" = "0" ] || { echo "STOP: run with sudo"; exit 1; }
[ -f "$F" ] || { echo "STOP: $F not found"; exit 1; }

if [ "${MODE:-switch}" = "back" ]; then
  last=$(ls -t $F.before-7.1-* 2>/dev/null | head -1)
  [ -n "$last" ] || { echo "STOP: no saved copy ($F.before-7.1-*)"; exit 1; }
  cp -p "$last" "$F" && systemctl restart $SVC && sleep 3
  systemctl is-active --quiet $SVC && echo "RESULT: back on the previous configuration ($last), FreeRADIUS running" \
    || { echo "RESULT: FreeRADIUS NOT running after going back: journalctl -u $SVC -n 50"; exit 4; }
  exit 0
fi

[ "$($PG -c "select count(*) from flyway_schema_history where version='2026101005' and success" 2>/dev/null)" = "1" ] \
  || { echo "STOP: V2026101005 is not applied yet: deploy first"; exit 1; }
systemctl is-active --quiet $SVC || { echo "STOP: FreeRADIUS is not running now; fix that first"; exit 1; }
grep -qE '^\s*login\s*=\s*"ibs_radius"' "$F" && { echo "Already logging in as ibs_radius: nothing to do"; exit 0; }

PW=$(openssl rand -hex 24)
$PG -c "ALTER ROLE ibs_radius LOGIN PASSWORD '$PW'" >/dev/null || { echo "STOP: could not set the password"; exit 2; }
docker exec -e PGPASSWORD="$PW" ibs-postgres sh -c 'psql -h "$(hostname -i | cut -d" " -f1)" -U ibs_radius -d ibsdb -X -Atc "select count(*) from radcheck"' >/dev/null 2>&1 \
  || { echo "STOP: ibs_radius cannot log in or read radcheck; nothing on FreeRADIUS was changed"; exit 2; }

stamp=$(date +%Y%m%d-%H%M%S)
cp -p "$F" "$F.before-7.1-$stamp"
sed -i -E "s/^(\s*)login\s*=.*/\1login = \"ibs_radius\"/; s/^(\s*)password\s*=.*/\1password = \"$PW\"/" "$F"
unset PW

if ! freeradius -C >/tmp/fr-check-$stamp 2>&1; then
  cp -p "$F.before-7.1-$stamp" "$F"
  echo "STOP: the new configuration does not check; the copy was put back, nothing restarted:"; tail -5 /tmp/fr-check-$stamp; exit 3
fi

systemctl restart $SVC; sleep 5
ok=yes
systemctl is-active --quiet $SVC || ok=no
conn=$($PG -c "select count(*) from pg_stat_activity where usename='ibs_radius' and application_name ilike 'FreeRADIUS%'")
[ "${conn:-0}" -ge 1 ] || ok=no
if [ "$ok" != "yes" ]; then
  cp -p "$F.before-7.1-$stamp" "$F"; systemctl restart $SVC
  echo "RESULT: FAILED (running=$(systemctl is-active $SVC), connections as ibs_radius=${conn:-0}); the previous configuration was put back."
  journalctl -u $SVC -n 20 --no-pager | grep -iE "error|fail|denied" | tail -5
  exit 4
fi
echo "RESULT: FreeRADIUS running and connected as ibs_radius ($conn connection(s)). Copy of the old module: $F.before-7.1-$stamp"
echo "Now: let one customer log in, then run the check in the reply (accounting and login results still written, company filled)."
