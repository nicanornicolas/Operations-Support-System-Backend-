#!/usr/bin/env bash
# Run ibs-api on this machine against the LOCAL COPY OF PRODUCTION DATA (ibsdb_rehearsal)
# with no effect on real routers, customers or Daraja:
#   no @Scheduled jobs, no Flyway, no Hibernate DDL, no company seeding,
#   no env-credential payments, WireGuard mocked, no WinBox/WebFig tunnels.
#
#   scripts/dev/run-prodcopy.sh            # port 8381, database ibsdb_rehearsal
#   PORT=8391 DB=ibsdb scripts/dev/run-prodcopy.sh
#
# Reads secrets (JWT, ENCRYPTION_SECRET_KEY, ...) from .env; the database login is the
# local container's (ibsuser), not the .env production login.
set -euo pipefail
cd "$(dirname "$0")/../.."

PORT="${PORT:-8381}"
DB="${DB:-ibsdb_rehearsal}"

if [ "$DB" = "ibsdb_prodcopy_20260926" ]; then
  echo "Refusing: ibsdb_prodcopy_20260926 is the untouched reference copy." >&2
  exit 1
fi

set -a; . ./.env; set +a

export SPRING_PROFILES_ACTIVE=dev,prodcopy
export SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:5433/${DB}"
export SPRING_DATASOURCE_USERNAME="${LOCAL_DB_USER:-ibsuser}"
export SPRING_DATASOURCE_PASSWORD="${LOCAL_DB_PASSWORD:-ibspass}"
export SPRING_FLYWAY_ENABLED=false
export SPRING_JPA_HIBERNATE_DDL_AUTO=none
export IBS_SCHEDULING_ENABLED=false
export INVOICE_SCHEDULER_ENABLED=false
export MPESA_SEED_COMPANIES_ON_STARTUP=false
export MPESA_LEGACY_ENV_FALLBACK_ENABLED=false
# Pull registration POSTs to Safaricom with decrypted production consumer keys. The
# prodcopy must never do that, even if someone later flips the default back on.
export MPESA_PULL_REGISTRATION_AUTO_ON_STARTUP=false
export WIREGUARD_MOCK=true
export TUNNEL_ENABLED=false
export TUNNEL_WEBFIG_ENABLED=false
export SERVER_PORT="$PORT"

echo "ibs-api (prodcopy) -> ${DB} on port ${PORT}; scheduling OFF; Daraja Pull registration OFF"
# -Dmaven.test.skip: local test sources are gitignored and can be stale.
exec ./mvnw -q spring-boot:run -Dmaven.test.skip=true \
  -Dspring-boot.run.arguments="--server.port=${PORT} --spring.jpa.show-sql=false"
