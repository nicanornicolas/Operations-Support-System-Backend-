#!/usr/bin/env bash
set -euo pipefail

# Verifies PPPoE/SLA leak remediation against the local repo, test harness, test DB, and backend.
# Required env for live checks:
#   BACKEND_URL=http://127.0.0.1:8381
#   DB_HOST=127.0.0.1 DB_PORT=5433 DB_NAME=ibsdb DB_USER=ibsuser DB_PASSWORD=...
#   VERIFY_RADIUS_USERNAME=<existing username created by RadiusUserService>

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"

fail() {
  echo "FAIL: $*" >&2
  exit 1
}

pass() {
  echo "PASS: $*"
}

echo "Step 1: run the seven-method PPPoE remediation harness."
./mvnw -q -Dtest=PppoeLeakRemediationIntegrationTest test
pass "PppoeLeakRemediationIntegrationTest passed all seven scenarios."

echo "Step 2: verify deprecated String overload and retry code are present."
grep -R '@Deprecated(forRemoval = true)' -n src/main/java/com/ikonex/ibs_api/customer/service/MikrotikService.java >/dev/null \
  || fail "MikrotikService.disconnectUser(String) is not marked deprecated for removal."
grep -R 'findByUsername(username)' -n src/main/java/com/ikonex/ibs_api/customer/service/MikrotikService.java >/dev/null \
  || fail "String overload does not look up PppoeAccount by username."
grep -R 'disconnectUser(account)' -n src/main/java/com/ikonex/ibs_api/customer/service/MikrotikService.java >/dev/null \
  || fail "String overload does not delegate to PppoeAccount overload."
pass "String overload fails safe and delegates through account lookup."

echo "Step 3: verify scheduler retry bucket query and idempotence guards."
grep -R 'findByStatusAndDisconnectAttemptedAtIsNotNullAndDisconnectConfirmedAtIsNull' -n src/main/java/com/ikonex/ibs_api/customer >/dev/null \
  || fail "Disconnect retry bucket repository query is missing."
grep -R 'setDisconnectConfirmedAt' -n src/main/java/com/ikonex/ibs_api/customer/scheduler/DisconnectScheduler.java >/dev/null \
  || fail "DisconnectScheduler does not set confirmed timestamp."
grep -R 'PPPoE disconnect retry' -n src/main/java/com/ikonex/ibs_api/customer/scheduler/DisconnectScheduler.java >/dev/null \
  || fail "Disconnect retry WARN log is missing."
pass "Disconnect scheduler retry bucket is wired."

echo "Step 4: verify duplicate entity guard and users-table consolidation."
users_table_count="$(grep -R '@Table(name = "users")' -n src/main/java/com/ikonex/ibs_api | wc -l | tr -d ' ')"
[ "$users_table_count" = "1" ] || fail "Expected exactly one @Table(name = \"users\"), found $users_table_count."
grep -R '@PostConstruct' -n src/main/java/com/ikonex/ibs_api/config/EntityTableCollisionValidator.java >/dev/null \
  || fail "EntityTableCollisionValidator does not run at startup."
pass "Only one users-table entity remains and startup validator is installed."

echo "Step 5: verify SLA scheduler uses EAT, flushes batches, and has bounded pagination."
grep -R 'BusinessTime.nowEat()' -n src/main/java/com/ikonex/ibs_api/tickets/scheduler/SlaEscalationScheduler.java >/dev/null \
  || fail "SLA scheduler is not using explicit Africa/Nairobi business time."
grep -R 'MAX_BATCH_ITERATIONS = 20' -n src/main/java/com/ikonex/ibs_api/tickets/scheduler/SlaEscalationScheduler.java >/dev/null \
  || fail "SLA scheduler batch bound is missing."
grep -R 'ticketRepository.flush()' -n src/main/java/com/ikonex/ibs_api/tickets/service/TicketService.java >/dev/null \
  || fail "TicketService.processEscalationBatch does not flush after saveAll."
TZ=UTC ./mvnw -q -Dtest=SlaEscalationSchedulerTest test
pass "SLA timezone and pagination guards verified under UTC JVM timezone."

echo "Step 6: verify backend responds if BACKEND_URL is reachable."
BACKEND_URL="${BACKEND_URL:-http://127.0.0.1:8381}"
if curl -fsS --max-time 5 "$BACKEND_URL/v3/api-docs" >/tmp/verify-pppoe-openapi.json 2>/tmp/verify-pppoe-curl.err; then
  pass "Backend responded at $BACKEND_URL/v3/api-docs."
else
  fail "Backend not reachable at $BACKEND_URL/v3/api-docs; start backend before running live verification."
fi

echo "Step 7: live SQL verification for radcheck and disconnect columns."
[ -n "${DB_HOST:-}" ] || fail "DB_HOST is required."
[ -n "${DB_NAME:-}" ] || fail "DB_NAME is required."
[ -n "${DB_USER:-}" ] || fail "DB_USER is required."
[ -n "${DB_PASSWORD:-}" ] || fail "DB_PASSWORD is required."
[ -n "${VERIFY_RADIUS_USERNAME:-}" ] || fail "VERIFY_RADIUS_USERNAME is required."
export PGPASSWORD="$DB_PASSWORD"
DB_PORT="${DB_PORT:-5432}"
psql_base=(psql -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 -tA)

"${psql_base[@]}" -c "SELECT 1 FROM information_schema.columns WHERE table_name='pppoe_accounts' AND column_name IN ('disconnect_attempted_at','disconnect_confirmed_at','disconnect_attempt_count') GROUP BY 1 HAVING count(*) = 3;" \
  | grep -qx '1' || fail "pppoe_accounts disconnect retry columns missing."
pass "pppoe_accounts retry columns exist."

password_count="$("${psql_base[@]}" -c "SELECT count(*) FROM radcheck WHERE username='${VERIFY_RADIUS_USERNAME}' AND attribute IN ('Cleartext-Password','NT-Password');")"
[ "$password_count" = "2" ] || fail "Expected exactly two password rows for $VERIFY_RADIUS_USERNAME, found $password_count."
nt_hash_ok="$("${psql_base[@]}" -c "SELECT count(*) FROM radcheck WHERE username='${VERIFY_RADIUS_USERNAME}' AND attribute='NT-Password' AND value ~ '^[0-9a-f]{32}$';")"
[ "$nt_hash_ok" = "1" ] || fail "NT-Password row for $VERIFY_RADIUS_USERNAME is missing or not 32 lowercase hex."
pass "Live radcheck dual-password rows verified for $VERIFY_RADIUS_USERNAME."

echo "DONE: PPPoE/SLA remediation verification checks passed."
