#!/usr/bin/env bash
# Wave 7, stage 7.2: FreeRADIUS only uses a login entry that belongs to the company of the
# router that asks.
#
# Run ON THE SERVER, as root, in the quiet window (before 06:00 EAT), only after seven days
# of "RADIUS_SHADOW ... mismatches=0" in the application log:
#   sudo bash radius_7_2_switch.sh               switch
#   sudo MODE=verify bash radius_7_2_switch.sh   10 minutes later: logins before and after
#   sudo MODE=back bash radius_7_2_switch.sh     put the previous queries back
#
# A refusal the owner has decided is correct (a customer of one company seen on another
# company's router) is acknowledged as user@router, comma-separated, and then does not
# stop the switch:
#   sudo ACCEPT='36:4C:E4:61:7B:71@10.8.16.7' bash radius_7_2_switch.sh
#
# What changes: three lookups in FreeRADIUS's queries.conf (login entries, reply settings,
# group membership) get one more condition: the entry's company is the company of the router
# named in the request. An entry without a company, and a request from a router the system
# does not know, are still accepted exactly as before (both are zero on production today;
# they are closed in stage 7.5).
#
# What it does (switch):
#   1. checks: FreeRADIUS running, not already switched, the lookup function usable by
#      FreeRADIUS's database user, and the same comparison the shadow makes, over the last
#      seven days of sessions: every customer who was online must still be accepted
#   2. keeps a copy of queries.conf, adds the condition to the three lookups
#   3. checks the configuration (freeradius -C) BEFORE restarting; puts the copy back if bad
#   4. restarts FreeRADIUS; if it does not come up, puts the copy back and restarts again
set -u
Q=${Q:-/etc/freeradius/3.0/mods-config/sql/main/postgresql/queries.conf}
PG=${PG:-docker exec -i ibs-postgres psql -U postgres -d ibsdb -X -At -v ON_ERROR_STOP=1}
SVC=freeradius
CHECK=${CHECK:-freeradius -C}
MARK="app.tenant_for_router_address"
# one call per row: an unknown router gives NULL, and the entry then compares with itself
COND="AND (tenant_id IS NULL OR tenant_id = coalesce(app.tenant_for_router_address(NULLIF('%{NAS-IP-Address}', '')), tenant_id))"

[ "$(id -u)" = "0" ] || { echo "STOP: run with sudo"; exit 1; }
[ -f "$Q" ] || { echo "STOP: $Q not found"; exit 1; }
MODE=${MODE:-switch}
ACCEPT=${ACCEPT:-}
[ -z "$ACCEPT" ] || printf '%s\n' "$ACCEPT" | grep -qE '^[0-9A-Za-z:._@,+-]*$' || { echo "STOP: ACCEPT may hold only user@router pairs separated by commas"; exit 1; }
restart() { [ -n "${NO_SERVICE:-}" ] && return 0; systemctl restart $SVC; sleep 4; systemctl is-active --quiet $SVC; }

if [ "$MODE" = "back" ]; then
  last=$(ls -t "$Q".before-7.2-* 2>/dev/null | grep -v switched-at | head -1)
  [ -n "$last" ] || { echo "STOP: no saved copy ($Q.before-7.2-*)"; exit 1; }
  cp -p "$last" "$Q"
  restart && echo "RESULT: previous queries back ($last), FreeRADIUS running" \
    || { echo "RESULT: FreeRADIUS NOT running after going back: journalctl -u $SVC -n 50"; exit 4; }
  exit 0
fi

if [ "$MODE" = "verify" ]; then
  at=$(ls -t "$Q".switched-at-* 2>/dev/null | head -1)
  [ -n "$at" ] || { echo "STOP: no switch found to verify"; exit 1; }
  since=$(cat "$at")
  echo "switched at $since (UTC)"
  echo "logins per 10 minutes, one hour before to now (accepted should not drop, refused should not jump):"
  echo "select '  '||to_char(slot,'HH24:MI')||' accepted='||a||' refused='||r from (select date_trunc('hour', authdate at time zone 'Africa/Nairobi') + floor(extract(minute from authdate at time zone 'Africa/Nairobi')/10)*interval '10 minutes' as slot, count(*) filter (where reply ilike '%accept%') as a, count(*) filter (where reply ilike '%reject%') as r from radpostauth where authdate > timestamptz '$since' - interval '1 hour' group by 1) t order by slot;" | $PG
  echo "refused since the switch although the username has a login entry (each one is worth a look):"
  echo "select '  '||count(*)||' x '||p.username||' entry_company='||coalesce((select c.code from radcheck r join companies c on c.id = r.tenant_id where r.username = p.username limit 1),'-') from radpostauth p where p.authdate > timestamptz '$since' and p.reply ilike '%reject%' and exists (select 1 from radcheck r where r.username = p.username) group by p.username order by count(*) desc limit 15;" | $PG
  [ -n "${NO_SERVICE:-}" ] || echo "  FreeRADIUS SQL errors since the switch: $(journalctl -u $SVC --since "$(date -d "$since" '+%Y-%m-%d %H:%M:%S')" --no-pager 2>/dev/null | grep -ciE 'rlm_sql.*(error|failed)')"
  exit 0
fi

# ---- switch: checks, nothing changed yet ----
[ -n "${NO_SERVICE:-}" ] || systemctl is-active --quiet $SVC || { echo "STOP: FreeRADIUS is not running now; fix that first"; exit 1; }
grep -q "$MARK" "$Q" && { echo "Already switched: $Q has the company condition. Nothing to do."; exit 0; }
[ "$(echo "select has_function_privilege('ibs_radius', 'app.tenant_for_router_address(text)', 'execute');" | $PG 2>/dev/null)" = "t" ] \
  || { echo "STOP: ibs_radius may not run app.tenant_for_router_address (V2026101005 missing?)"; exit 1; }
for name in authorize_check_query authorize_reply_query group_membership_query; do
  n=$(awk -v name="$name" '$0 ~ "^"name"[ \t]*=" {inq=1} inq && /^[ \t]*ORDER BY/ {c++; inq=0} END{print c+0}' "$Q")
  [ "$n" = "1" ] || { echo "STOP: $name in $Q does not have the expected shape (ORDER BY lines found: $n); nothing changed"; exit 1; }
done

echo "would the switch refuse anyone who was online in the last 7 days?"
would=$(echo "
with recent as (
    select distinct a.username, split_part(a.nasipaddress::text, '/', 1) as nas,
           app.tenant_for_router_address(nullif(a.nasipaddress::text, '')) as router_company
      from radacct a
     where coalesce(a.acctupdatetime, a.acctstarttime) > now() - interval '7 days')
select r.username||' router='||r.nas||' router_company='||(select code from companies where id = r.router_company)
       ||' entry_company='||(select string_agg(distinct c.code, ',') from radcheck e join companies c on c.id = e.tenant_id where e.username = r.username)
  from recent r
 where r.router_company is not null
   and exists (select 1 from radcheck e where e.username = r.username)
   and not exists (select 1 from radcheck e where e.username = r.username
                      and (e.tenant_id is null or e.tenant_id = r.router_company));" | $PG) \
  || { echo "STOP: the comparison could not be run; nothing changed"; exit 1; }
acknowledged=""; refused=""
while IFS= read -r line; do
  [ -n "$line" ] || continue
  pair="${line%% router_company=*}"; pair="${pair/ router=/@}"
  if [ -n "$ACCEPT" ] && printf ',%s,' "$ACCEPT" | grep -qF ",$pair,"; then
    acknowledged="$acknowledged$line"$'\n'
  else
    refused="$refused$line"$'\n'
  fi
done <<< "$would"
if [ -n "$acknowledged" ]; then
  echo "  refused after the switch, acknowledged as correct (ACCEPT):"
  printf '%s' "$acknowledged" | head -20 | sed 's/^/    /'
fi
if [ -n "$refused" ]; then
  echo "STOP: these customers have a login entry only under another company than their router. Nothing changed."
  echo "If a refusal is correct, acknowledge it with ACCEPT='user@router' (see the top of this script):"
  printf '%s' "$refused" | head -20 | sed 's/^/  /'
  exit 1
fi
echo "  nobody else. Entries without a company: $(echo "select count(distinct username) from radcheck where tenant_id is null;" | $PG)"

# ---- change ----
stamp=$(date +%Y%m%d-%H%M%S)
cp -p "$Q" "$Q.before-7.2-$stamp"
awk -v cond="$COND" '
  /^(authorize_check_query|authorize_reply_query|group_membership_query)[ \t]*=/ {inq=1}
  inq && /^[ \t]*ORDER BY/ {print "\t" cond " \\"; inq=0}
  {print}' "$Q.before-7.2-$stamp" > "$Q.new" && cat "$Q.new" > "$Q" && rm -f "$Q.new"
[ "$(grep -c "$MARK" "$Q")" = "3" ] || { cp -p "$Q.before-7.2-$stamp" "$Q"; echo "STOP: the edit did not produce three conditions; the copy was put back"; exit 3; }

if ! $CHECK >"/tmp/fr-7.2-check-$stamp" 2>&1; then
  cp -p "$Q.before-7.2-$stamp" "$Q"
  echo "STOP: the new configuration does not check; the copy was put back, nothing restarted:"; tail -5 "/tmp/fr-7.2-check-$stamp"; exit 3
fi
date -u +%Y-%m-%dT%H:%M:%SZ > "$Q.switched-at-$stamp"
if ! restart; then
  cp -p "$Q.before-7.2-$stamp" "$Q"; restart
  echo "RESULT: FAILED, FreeRADIUS did not start with the new queries; the previous ones were put back (running=$(systemctl is-active $SVC))."
  exit 4
fi
echo "RESULT: FreeRADIUS running with company-aware lookups. Copy of the old file: $Q.before-7.2-$stamp"
echo "NOW: let one customer log in on each router, and in 10 minutes run: sudo MODE=verify bash $0"
