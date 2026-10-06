#!/usr/bin/env bash
# Brings ibs-api back up after a failed database-user switch (ops guide Part H).
#
# Symptom: ibs-api does not start; its log says
#   FATAL: password authentication failed for user "postgres"
# Cause: the compose file reads the new users' PASSWORDS from .env (DB_APP_PASSWORD,
# DB_MIGRATOR_PASSWORD) while their NAMES (DB_APP_USERNAME, DB_MIGRATOR_USERNAME) are not
# set, so it logs in as the old user with a new user's password.
#
# The script looks at what is really in place and does ONE of two things:
#   FORWARD  the new users exist, own nothing they should not, and their passwords work
#            -> name them in .env, so the application runs as ibs_app (Part H finished)
#   BACK     anything is missing -> switch the four new settings off in .env, so the
#            application logs in as before
# It changes only .env (a copy is kept first) and restarts only ibs-api. It never changes a
# database password, a table or any data. Safe to run again.
#
# Run from the laptop:  ssh ibsadmin@92.205.59.234 'bash -s' < scripts/ops/d3_recover.sh
set -u

APP_DIR="${APP_DIR:-/home/ibsadmin/ibs-api}"
PG="${PG_CONTAINER:-ibs-postgres}"
DB="${DB_NAME:-ibsdb}"
SU="${PG_SUPERUSER:-postgres}"                 # the user that can log in over the local socket
RESTART="${RESTART_CMD:-docker compose up -d --no-deps ibs-api}"

cd "$APP_DIR" || { echo "STOP: $APP_DIR not found"; exit 1; }
[ -f .env ] || { echo "STOP: no .env in $APP_DIR"; exit 1; }
[ -w .env ] || { echo "STOP: .env is not writable by $(whoami). Run:  sudo chown $(whoami) $APP_DIR/.env   then run this script again."; exit 1; }

val() { grep -E "^$1=" .env | tail -1 | cut -d= -f2-; }
sql() { docker exec "$PG" psql -U "$SU" -d "$DB" -X -Atc "$1" 2>/dev/null; }
# Logs in the way the application does (password checked), not over the trusted local socket.
can_login() { docker exec -e PGPASSWORD="$2" "$PG" sh -c 'psql -h "$(hostname -i | cut -d" " -f1)" -U "$0" -d "$1" -X -Atc "select 1"' "$1" "$DB" >/dev/null 2>&1; }

docker exec "$PG" true 2>/dev/null || { echo "STOP: container $PG is not running"; exit 1; }
[ "$(sql 'select 1')" = "1" ] || { echo "STOP: cannot reach database $DB in $PG as $SU"; exit 1; }

roles=$(sql "select count(*) from pg_roles where rolname in ('ibs_app','ibs_migrator','ibs_owner')")
not_owned=$(sql "select count(*) from pg_class c join pg_namespace n on n.oid=c.relnamespace where n.nspname='public' and c.relkind in ('r','p') and pg_get_userbyid(c.relowner) <> 'ibs_owner' and not exists (select 1 from pg_depend d where d.objid=c.oid and d.deptype='e')")
app_pw="$(val DB_APP_PASSWORD)"; mig_pw="$(val DB_MIGRATOR_PASSWORD)"
old_user="$(val DB_USERNAME)"; old_pw="$(val DB_PASSWORD)"

echo "state: new users present=$roles of 3 | tables not yet handed over=$not_owned | DB_APP_PASSWORD $( [ -n "$app_pw" ] && echo set || echo missing ) | DB_MIGRATOR_PASSWORD $( [ -n "$mig_pw" ] && echo set || echo missing ) | DB_APP_USERNAME=$(val DB_APP_USERNAME) | DB_MIGRATOR_USERNAME=$(val DB_MIGRATOR_USERNAME) | DB_USERNAME=$old_user"

cp .env ".env.before-recover-$(date +%Y%m%d-%H%M%S)"

forward=no
# MODE=back forces the return to the old user, whatever is in place:
#   ssh ibsadmin@92.205.59.234 'MODE=back bash -s' < scripts/ops/d3_recover.sh
if [ "${MODE:-auto}" = "back" ]; then
  echo "MODE=back: going back to the old user was asked for"
  if ! can_login "$old_user" "$old_pw"; then
    echo "STOP: DB_USERNAME / DB_PASSWORD in .env do not log in to the database, so going back would not work."
    echo "      Nothing was changed and nothing was restarted. Send this output."
    exit 2
  fi
elif [ "$roles" = "3" ] && [ "$not_owned" = "0" ] && [ -n "$app_pw" ] && [ -n "$mig_pw" ] \
   && can_login ibs_app "$app_pw" && can_login ibs_migrator "$mig_pw"; then
  forward=yes
fi

if [ "$forward" = "yes" ]; then
  echo "decision: FORWARD - the new users are ready; naming them in .env"
  sed -i '/^#\?DB_APP_USERNAME=/d; /^#\?DB_MIGRATOR_USERNAME=/d' .env
  printf 'DB_APP_USERNAME=ibs_app\nDB_MIGRATOR_USERNAME=ibs_migrator\n' >> .env
else
  echo "decision: BACK - the new users are not completely in place; switching the new settings off"
  sed -i 's/^DB_APP_/#DB_APP_/; s/^DB_MIGRATOR_/#DB_MIGRATOR_/' .env
  if ! can_login "$old_user" "$old_pw"; then
    echo "STOP: DB_USERNAME / DB_PASSWORD in .env do not log in to the database either."
    echo "      The application was using a different password before today (probably written in the old"
    echo "      docker-compose.yml). Nothing was restarted. Send this output, and the list from:"
    echo "        ls -la $APP_DIR/docker-compose.yml* $APP_DIR/.env*"
    exit 2
  fi
fi

echo "restarting ibs-api ..."
$RESTART || { echo "STOP: restart command failed"; exit 3; }
[ -n "${RESTART_CMD:-}" ] && { echo "(dry run: not waiting for the application)"; exit 0; }
result=""
for i in $(seq 1 60); do
  sleep 5
  log=$(docker logs --since 10m ibs-api 2>&1)
  if echo "$log" | grep -q "Started IbsApiApplication"; then result=up; break; fi
  if echo "$log" | grep -qE "APPLICATION FAILED|password authentication failed"; then result=failed; break; fi
done
case "$result" in
  up)     echo "RESULT: ibs-api is up";;
  failed) echo "RESULT: ibs-api did NOT start"; echo "$log" | grep -E "APPLICATION FAILED|password authentication failed|Caused by" | tail -5; exit 4;;
  *)      echo "RESULT: UNKNOWN - no start or failure line within 5 minutes. Check:  docker logs --tail 50 ibs-api";;
esac
echo "permission errors since the restart: $(echo "$log" | grep -ciE "permission denied|must be owner")"
sql "select 'connects as: ' || coalesce(string_agg(distinct usename, ', '), '(no connection yet)') from pg_stat_activity where datname = current_database() and application_name ilike '%JDBC%'"
