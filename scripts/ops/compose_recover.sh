#!/usr/bin/env bash
# Brings ibs-api back up after the server's docker-compose.yml was replaced by the one in the
# repository.
#
# Symptom: ibs-api restarts in a loop; its log says
#   tv.portal-token.secret (TV_PORTAL_TOKEN_SECRET) must be set to at least 32 characters
# Cause: the repository's compose file passes a fixed list of settings to the application.
# Settings that are in the server's .env but not in that list (TV_PORTAL_TOKEN_SECRET and
# about fifty optional ones) no longer reach it.
#
# What the script does:
#   1. keeps a copy of docker-compose.yml and .env
#   2. writes docker-compose.override.yml, which hands every setting in .env to ibs-api
#      (docker compose reads that file by itself, also on the next CI deploy)
#   3. if .env has no usable TV_PORTAL_TOKEN_SECRET, creates one (only TV portal links that
#      are open right now stop working; customers reopen the link)
#   4. recreates only ibs-api and reports whether it started
# It never touches the database. Safe to run again.
#
# Run from the laptop:  ssh ibsadmin@92.205.59.234 'bash -s' < scripts/ops/compose_recover.sh
set -u

APP_DIR="${APP_DIR:-/home/ibsadmin/ibs-api}"
PG="${PG_CONTAINER:-ibs-postgres}"
DB="${DB_NAME:-ibsdb}"
SU="${PG_SUPERUSER:-postgres}"
OVERRIDE=docker-compose.override.yml

cd "$APP_DIR" || { echo "STOP: $APP_DIR not found"; exit 1; }
[ -f .env ] || { echo "STOP: no .env in $APP_DIR"; exit 1; }
[ -w .env ] || { echo "STOP: .env is not writable by $(whoami)"; exit 1; }

val() { grep -E "^$1=" .env | tail -1 | cut -d= -f2- | sed -e 's/^["'"'"']//' -e 's/["'"'"']$//'; }

stamp=$(date +%Y%m%d-%H%M%S)
cp docker-compose.yml "docker-compose.yml.before-recover-$stamp"
cp .env ".env.before-recover-$stamp"; chmod 600 ".env.before-recover-$stamp"

echo "compose and .env files in $APP_DIR (an older docker-compose copy here would be the file from before today):"
ls -la --time-style=long-iso docker-compose* .env* 2>/dev/null | awk '{print "  " $6, $7, $5, $8}'

# Settings the application reads that the repository's compose file does not pass. Names only.
NAMES="TV_PORTAL_TOKEN_SECRET TV_PORTAL_TOKEN_TTL_MINUTES WIREGUARD_INTERFACE WIREGUARD_SERVER_PUBLIC_IP
WIREGUARD_TUNNEL_BASE_IP WIREGUARD_TUNNEL_POOL ZTP_PUBLIC_BASE_URL ZTP_FETCH_CHECK_CERTIFICATE
ZTP_HOTSPOT_NETWORK_PREFIX ZTP_PPPOE_NETWORK_PREFIX ZTP_TOKEN_TTL_MINUTES TUNNEL_WEBFIG_TARGET_PORT
TUNNEL_WINBOX_TARGET_PORT RADIUS_COA_ENABLED RADIUS_COA_PORT RADIUS_COA_DEFAULT_SECRET
RADIUS_ACCT_INTERIM_INTERVAL_SECONDS HOTSPOT_RADIUS_ONLY MIKROTIK_WALLED_GARDEN_API_HOST
MIKROTIK_WALLED_GARDEN_EXTRA_HOSTS SNMP_TIMEOUT_MS SPRING_DATASOURCE_POOL_SIZE APP_BOOTSTRAP_EMAIL
APP_BOOTSTRAP_TOKEN APP_BOOTSTRAP_USERNAME MPESA_CALLBACK_ALLOWED_IPS MPESA_DEFAULT_COMPANY_CODE
MPESA_FALLBACK_ACCOUNT_TYPE MPESA_LEGACY_ENV_FALLBACK_ENABLED MPESA_TILL_NUMBER
MPESA_SEED_COMPANIES_ON_STARTUP MPESA_PULL_REGISTRATION_AUTO_ON_STARTUP MPESA_PULL_REGISTER_AUTH
MPESA_PULL_REGISTER_TIMEOUT MPESA_PULL_REGISTER_URL MPESA_PULL_TRANSACTIONS_URL MPESA_STK_QUERY_URL
MPESA_TRANSACTION_STATUS_URL MPESA_REVERSAL_URL MPESA_ACCOUNT_BALANCE_URL
MPESA_ADRINOLD_CONSUMER_KEY MPESA_ADRINOLD_CONSUMER_SECRET MPESA_ADRINOLD_PASSKEY MPESA_ADRINOLD_SHORTCODE
MPESA_BEDAK_CONSUMER_KEY MPESA_BEDAK_CONSUMER_SECRET MPESA_BEDAK_PASSKEY MPESA_BEDAK_SHORTCODE
MPESA_BEESMART_CONSUMER_KEY MPESA_BEESMART_CONSUMER_SECRET MPESA_BEESMART_PASSKEY MPESA_BEESMART_SHORTCODE"
in_env=""; for n in $NAMES; do [ -n "$(val "$n")" ] && in_env="$in_env $n"; done
echo "settings in .env that were not reaching the application:${in_env:- (none)}"

if [ "$(val TV_PORTAL_TOKEN_SECRET | tr -d '\n' | wc -c)" -ge 32 ]; then
  echo "TV_PORTAL_TOKEN_SECRET: already in .env, kept"
else
  command -v openssl >/dev/null || { echo "STOP: openssl not found, cannot create the secret"; exit 1; }
  sed -i '/^TV_PORTAL_TOKEN_SECRET=/d' .env
  [ -n "$(tail -c1 .env)" ] && echo >> .env
  echo "TV_PORTAL_TOKEN_SECRET=$(openssl rand -hex 32)" >> .env
  echo "TV_PORTAL_TOKEN_SECRET: was not in .env, a new one was created"
fi

if [ -f "$OVERRIDE" ] && ! grep -q "env_file" "$OVERRIDE"; then
  echo "STOP: $OVERRIDE already exists with other content. Nothing was restarted. Send this output and:  cat $APP_DIR/$OVERRIDE"
  exit 2
fi
cat > "$OVERRIDE" <<'YAML'
# Server only. Hands every setting in .env to the application, so a setting the main compose
# file does not list still reaches it. Values listed in docker-compose.yml win.
services:
  ibs-api:
    env_file:
      - .env
YAML
if ! docker compose config >/dev/null 2>"/tmp/compose-check-$stamp"; then
  echo "STOP: docker compose does not accept the files:"; tail -5 "/tmp/compose-check-$stamp"
  rm -f "$OVERRIDE"; echo "$OVERRIDE removed again; nothing was restarted."
  exit 2
fi

echo "recreating ibs-api ..."
docker compose up -d --no-deps --force-recreate ibs-api >/dev/null 2>&1 || { echo "STOP: docker compose up failed"; exit 3; }
result=""
for i in $(seq 1 60); do
  sleep 5
  log=$(docker logs ibs-api 2>&1)
  if echo "$log" | grep -q "Started IbsApiApplication"; then result=up; break; fi
  if echo "$log" | grep -qE "Application run failed|APPLICATION FAILED"; then result=failed; break; fi
done
case "$result" in
  up)     echo "RESULT: ibs-api is up";;
  failed) echo "RESULT: ibs-api did NOT start. Reason:"
          echo "$log" | grep -E "Caused by|APPLICATION FAILED|Description:|Action:" | cut -c1-300 | tail -6;;
  *)      echo "RESULT: UNKNOWN - no start or failure line within 5 minutes. Last lines:"; echo "$log" | tail -8 | cut -c1-300;;
esac
echo "api answers: $(curl -s -o /dev/null -m 10 -w '%{http_code}' http://127.0.0.1:8381/actuator/health)"
echo "permission errors since the restart: $(echo "$log" | grep -ciE "permission denied|must be owner")"
docker exec "$PG" psql -U "$SU" -d "$DB" -X -Atc "select 'connects as: ' || coalesce(string_agg(distinct usename, ', '), '(no connection yet)') from pg_stat_activity where datname = current_database() and application_name ilike '%JDBC%'" 2>/dev/null
[ "$result" = "up" ] || exit 4
