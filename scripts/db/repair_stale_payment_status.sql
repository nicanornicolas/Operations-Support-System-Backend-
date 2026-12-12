-- ============================================================================
-- Repair stale trigger_payments.status on payments that were charged and booked.
--
-- Run as postgres against ibsdb:
--     docker exec -i ibs-postgres psql -U postgres -d ibsdb -f - < scripts/db/repair_stale_payment_status.sql
--
-- THE SCRIPT IS READ-ONLY UNTIL THE TOGGLE BELOW IS EDITED.
--
-- What is wrong (verified 2026-10-02 against production):
--   23 payments carry status = 'PENDING_USER_PIN'. Each of them has a real 10-char
--   M-Pesa receipt, a 1110 (M-Pesa receivable) account_postings row, and a posting
--   timestamp EARLIER than the payment's updated_at. That is the lost-update
--   signature: the ledger write landed, then a later writer clobbered the status.
--
--   The money was received and the GL entry exists. Only the status string lies.
--
-- Why only status is fixed, and nothing is reversed or hidden:
--   PaymentsReceivedService derives the connection badge from radacct accounting
--   records (never from trigger_payments.status), so these rows already render as
--   PAID / NOT_CONNECTED on the Payments Ledger -- the "paid but not connected"
--   tile. That is the true reading and the compensation worklist. The postings are
--   correct and stay. The rows stay visible.
--
-- Why the status still matters -- exactly two consumers:
--   DashboardMetricsRepository  TRIGGER_PAID = (status = 'COMPLETED' OR status LIKE 'PAID%')
--       -> PENDING_USER_PIN is not counted as collected; dashboard under-reports
--          by 23 payments (Ksh 23).
--   ReconciliationDayService   settled = issuccessfull AND COALESCE(status,'') NOT IN
--       ('PENDING','PENDING_USER_PIN','INITIATING')
--       -> these payments are excluded from settled totals.
--
-- The mapping written below is uniform for all 23 rows:
--   status       -> 'PAID_GL_POSTED'   (matches LIKE 'PAID%', so TRIGGER_PAID starts counting)
--   issuccessfull-> true
--   settled_at   -> the posting's occurred_at, DERIVED from account_postings, not guessed
--                   from updated_at -- updated_at is precisely the clobbered column.
--
-- PAID_GL_PENDING is deliberately NOT used: it means "settled but the GL write
-- failed", and it is only set in the catch around postPaymentSettlement. Every row
-- here HAS a 1110 posting, so that status would be a new false statement.
--
-- BEFORE RUNNING: back up first.
--     docker exec ibs-postgres pg_dump -U postgres -d ibsdb -Fc -f /tmp/ibsdb-pre-repair.dump
--     docker cp ibs-postgres:/tmp/ibsdb-pre-repair.dump ./ibsdb-pre-repair.dump
--
-- Usage:
--   1. run as-is            -> dry run, prints the exact rows that would change
--   2. review the dry run
--   3. set apply_repair to true, and expected_rows to the count the dry run printed
--   4. re-run              -> asserts the row count and commits, or aborts
--
-- Rollback: the UPDATE is guarded on the OLD value, so it cannot clobber a status
-- written after the repair. To revert deliberately, restore from the pg_dump above.
-- ============================================================================

\set ON_ERROR_STOP on
\timing on

-- === TOGGLES ================================================================
-- Expected number of rows the fingerprint matches. The dry run states the actual
-- count; if it is not 23, STOP and investigate rather than editing this to match.
\set expected_rows 23

-- Flip to true to write. Everything before this line is read-only.
\set apply_repair false

-- ============================================================================
-- 1. PREFLIGHT -- the fingerprint compares timestamps, so the comparison is only
--    sound if both sides are naive local datetimes in one zone. Verified on
--    2026-10-02: all five are `timestamp without time zone`. This re-checks it
--    rather than trusting that, and aborts if the schema has drifted.
-- ============================================================================
\echo '=== 1. PREFLIGHT: timestamp column types (all five must be "timestamp without time zone") ==='

SELECT c.table_name,
       c.column_name,
       c.data_type
  FROM information_schema.columns c
 WHERE (c.table_schema = 'public'
        AND c.table_name IN ('trigger_payments', 'account_postings')
        AND c.data_type LIKE 'timestamp%')
 ORDER BY c.table_name, c.ordinal_position;

DO $preflight$
DECLARE
    v_bad text;
BEGIN
    SELECT string_agg(format('%I.%I is %s', table_name, column_name, data_type), ', ' ORDER BY column_name)
      INTO v_bad
      FROM information_schema.columns
     WHERE table_schema = 'public'
       AND data_type = 'timestamp with time zone'
       AND (table_name, column_name) IN (
               ('trigger_payments', 'datecreated'),
               ('trigger_payments', 'updated_at'),
               ('trigger_payments', 'settled_at'),
               ('account_postings', 'occurred_at'),
               ('account_postings', 'created_at'));

    IF v_bad IS NOT NULL THEN
        RAISE EXCEPTION 'ABORT: the lost-update fingerprint compares naive timestamps, but: %', v_bad;
    END IF;
END
$preflight$;

\echo ''
\echo '--- fingerprint columns present (5 expected) ---'

SELECT c.table_name || '.' || c.column_name AS column,
       c.data_type
  FROM information_schema.columns c
 WHERE c.table_schema = 'public'
   AND (c.table_name, c.column_name) IN (
           ('trigger_payments', 'datecreated'),
           ('trigger_payments', 'updated_at'),
           ('trigger_payments', 'settled_at'),
           ('account_postings', 'occurred_at'),
           ('account_postings', 'created_at'))
 ORDER BY 1;

-- The five must all be present, not merely timestamp-typed. Without settled_at the
-- mapping in section 4 cannot be written, so this aborts rather than proceeding to
-- a query that would fail later on an opaque "column does not exist" error.
DO $columns$
DECLARE
    v_missing text;
BEGIN
    SELECT string_agg(t.c, ', ' ORDER BY t.c)
      INTO v_missing
      FROM unnest(ARRAY['trigger_payments.datecreated',
                        'trigger_payments.updated_at',
                        'trigger_payments.settled_at',
                        'account_postings.occurred_at',
                        'account_postings.created_at']) AS t(c)
     WHERE NOT EXISTS (SELECT 1
                         FROM information_schema.columns c
                        WHERE c.table_schema = 'public'
                          AND c.table_name || '.' || c.column_name = t.c);

    IF v_missing IS NOT NULL THEN
        RAISE EXCEPTION 'ABORT: this repair needs these columns, which do not exist: %. The target schema is behind the baseline migration -- do not apply the repair against it.', v_missing;
    END IF;
END
$columns$;

-- ============================================================================
-- 2. THE FINGERPRINT
--
--    status = 'PENDING_USER_PIN'      only the stale bucket
--      AND a real receipt            10 chars, uppercase alnum -- excludes
--                                     never-charged attempts
--      AND a 1110 posting exists     the GL write actually landed
--      AND posted_at < updated_at    the lost-update signature: a later write
--                                     landed after the ledger posting
--
--    The last clause is what makes this narrow. A PENDING_USER_PIN that was never
--    charged has no posting, so it is untouched -- those are ordinary abandoned
--    pushes and must stay that way.
--
--    settled_at is NOT part of the predicate, so the count the plan validated (23)
--    still holds. The dry run prints current settled_at for every candidate so an
--    already-settled row would be visible before anything is written.
-- ============================================================================
\echo '=== 2. DRY RUN: the fingerprint (read-only) ==='
\echo ''
\echo '--- 2a. bucket matrix: PENDING_USER_PIN split by fingerprint ---'

SELECT CASE
           WHEN p.posting_count = 0 THEN 'no 1110 posting (never charged -- LEAVE ALONE)'
           WHEN p.posted_at >= tp.updated_at THEN 'posting not older than updated_at (no lost update -- LEAVE ALONE)'
           WHEN COALESCE(tp.mpesa_receipt, '') !~ '^[A-Z0-9]{10}$' THEN 'no valid receipt (LEAVE ALONE)'
           ELSE 'REPAIRABLE (matches fingerprint)'
       END AS bucket,
       count(*) AS payments,
       COALESCE(sum(tp.amount), 0) AS amount
  FROM trigger_payments tp
  LEFT JOIN LATERAL (
           SELECT count(*) AS posting_count, min(ap.occurred_at) AS posted_at
             FROM account_postings ap
            WHERE ap.source_id = tp.id
              AND ap.account_code = '1110'
       ) p ON TRUE
 WHERE tp.status = 'PENDING_USER_PIN'
 GROUP BY 1
 ORDER BY 1;

\echo ''
\echo '--- 2b. exact rows that would change, before / after ---'

SELECT tp.id,
       tp.company_id,
       tp.customer_number,
       tp.mpesa_receipt,
       tp.amount,
       tp.datecreated,
       p.posted_at                AS posting_occurred_at,
       tp.updated_at,
       extract(epoch FROM (tp.updated_at - p.posted_at))::bigint AS clobbered_after_seconds,
       tp.settled_at              AS settled_at_before,
       p.posted_at                AS settled_at_after,
       tp.issuccessfull           AS issuccessfull_before,
       p.source_types,
       tp.status                  AS status_before,
       'PAID_GL_POSTED'           AS status_after
  FROM trigger_payments tp
  JOIN LATERAL (
           SELECT min(ap.occurred_at) AS posted_at,
                  count(*)             AS posting_count,
                  string_agg(DISTINCT ap.source_type, ',') AS source_types
             FROM account_postings ap
            WHERE ap.source_id = tp.id
              AND ap.account_code = '1110'
       ) p ON TRUE
 WHERE tp.status = 'PENDING_USER_PIN'
   AND COALESCE(tp.mpesa_receipt, '') ~ '^[A-Z0-9]{10}$'
   AND p.posting_count > 0
   AND p.posted_at < tp.updated_at
 ORDER BY tp.datecreated, tp.id;

-- ============================================================================
-- 3. ROW-COUNT ASSERTION GATE (before any write)
-- ============================================================================
\echo ''
\echo '--- 3. count check ---'

-- \gset, not a `backtick` \set: psql runs a backticked command through the shell, so
-- the query's own quotes break it. \gset captures the value without a shell.
SELECT count(*) AS fingerprint_rows
  FROM trigger_payments tp
  JOIN LATERAL (
           SELECT count(*) AS posting_count, min(ap.occurred_at) AS posted_at
             FROM account_postings ap
            WHERE ap.source_id = tp.id
              AND ap.account_code = '1110'
       ) p ON TRUE
 WHERE tp.status = 'PENDING_USER_PIN'
   AND COALESCE(tp.mpesa_receipt, '') ~ '^[A-Z0-9]{10}$'
   AND p.posting_count > 0
   AND p.posted_at < tp.updated_at
\gset

SELECT :fingerprint_rows::bigint AS fingerprint_rows,
       :expected_rows::bigint    AS expected_rows,
       CASE WHEN :fingerprint_rows::bigint = :expected_rows::bigint
            THEN 'MATCH -- safe to apply'
            ELSE 'MISMATCH -- DO NOT APPLY; investigate before changing anything'
       END AS verdict;

-- ============================================================================
-- 4. APPLY (only when apply_repair = true)
-- ============================================================================
\if :apply_repair
\echo ''
\echo '=== 4. APPLYING THE REPAIR ==='

SET ibs.repair_expected_rows = :expected_rows;

BEGIN;

-- The whole UPDATE lives in one DO block so the row count is asserted against the
-- rows actually touched. A mismatch RAISEs, which aborts the transaction, so a
-- partial or unexpected write cannot commit.
DO $apply$
DECLARE
    v_expected int := current_setting('ibs.repair_expected_rows')::int;
    v_count    int;
BEGIN
    UPDATE trigger_payments tp
       SET status        = 'PAID_GL_POSTED',
           issuccessfull = true,
           settled_at    = p.posted_at
      FROM (SELECT ap.source_id, min(ap.occurred_at) AS posted_at
              FROM account_postings ap
             WHERE ap.account_code = '1110'
             GROUP BY ap.source_id) p
     WHERE p.source_id = tp.id
       AND tp.status = 'PENDING_USER_PIN'
       AND COALESCE(tp.mpesa_receipt, '') ~ '^[A-Z0-9]{10}$'
       AND p.posted_at < tp.updated_at;

    GET DIAGNOSTICS v_count = ROW_COUNT;

    RAISE NOTICE 'updated % row(s)', v_count;

    IF v_count <> v_expected THEN
        RAISE EXCEPTION 'ABORT: fingerprint matched % row(s), expected %. Transaction rolled back; nothing was written.',
              v_count, v_expected;
    END IF;
END
$apply$;

COMMIT;

RESET ibs.repair_expected_rows;
\echo ''
\echo '--- committed ---'
\else
\echo ''
\echo '=== 4. SKIPPED: apply_repair is false. Nothing was written. ==='
\echo '    Set \set apply_repair true, and expected_rows to the fingerprint_rows count above.'
\endif

-- ============================================================================
-- 5. AFTER-REPORT
-- ============================================================================
\echo ''
\echo '=== 5. VERIFICATION ==='

\echo '--- 5a. the repairable bucket must now be empty ---'

SELECT tp.status,
       count(*) AS payments,
       COALESCE(sum(tp.amount), 0) AS amount
  FROM trigger_payments tp
  JOIN LATERAL (
           SELECT min(ap.occurred_at) AS posted_at
             FROM account_postings ap
            WHERE ap.source_id = tp.id
              AND ap.account_code = '1110'
       ) p ON TRUE
 WHERE tp.status = 'PENDING_USER_PIN'
   AND p.posted_at IS NOT NULL
 GROUP BY tp.status;

\echo ''
\echo '--- 5b. the repaired rows (status, issuccessfull, derived settled_at) ---'

SELECT tp.status,
       tp.issuccessfull,
       tp.settled_at,
       p.posted_at                 AS posting_occurred_at,
       count(*)                    AS payments,
       COALESCE(sum(tp.amount), 0) AS amount
  FROM trigger_payments tp
  JOIN LATERAL (
           SELECT min(ap.occurred_at) AS posted_at
             FROM account_postings ap
            WHERE ap.source_id = tp.id
              AND ap.account_code = '1110'
       ) p ON TRUE
 WHERE tp.status = 'PAID_GL_POSTED'
   AND tp.settled_at = p.posted_at
 GROUP BY tp.status, tp.issuccessfull, tp.settled_at, p.posted_at
 ORDER BY tp.settled_at;

\echo ''
\echo '--- 5c. THE IMPORTANT CHECK: the rows must still be VISIBLE on the ledger. ---'
\echo '--- Payments Ledger "paid but not connected" is expected to rise by 23. If any'
\echo '--- row disappears from the ledger, the fix did something it should not have. ---'

SELECT tp.status,
       count(*)                    AS payments,
       count(r.radacctid)          AS with_radacct_session,
       count(*) FILTER (WHERE r.radacctid IS NULL) AS paid_never_connected
  FROM trigger_payments tp
  LEFT JOIN radacct r
         ON (r.username = tp.voucher_code OR UPPER(r.username) = UPPER(tp.customer_number))
        AND r.acctstarttime BETWEEN tp.datecreated AND tp.datecreated + interval '2 hours'
 WHERE tp.status = 'PAID_GL_POSTED'
   AND tp.settled_at >= TIMESTAMP '2026-09-01'
 GROUP BY tp.status;

\echo ''
\echo '--- 5d. dashboard collected total (TRIGGER_PAID) for the affected window ---'

SELECT count(*)              AS trigger_paid_payments,
       COALESCE(sum(tp.amount), 0) AS trigger_paid_amount
  FROM trigger_payments tp
 WHERE (tp.status = 'COMPLETED' OR tp.status LIKE 'PAID%')
   AND tp.datecreated >= TIMESTAMP '2026-09-01'
   AND tp.datecreated <  TIMESTAMP '2026-10-01';

\echo ''
\echo '--- 5e. sanity: nothing still claims settled-but-unposted ---'

SELECT tp.status, count(*)
  FROM trigger_payments tp
 WHERE tp.status = 'PAID_GL_PENDING'
   AND NOT EXISTS (SELECT 1 FROM account_postings ap
                    WHERE ap.source_id = tp.id AND ap.account_code = '1110')
 GROUP BY 1;

-- ============================================================================
-- FOLLOW-UP (no manual action required)
--   * ReconciliationDayService now includes these payments in settled totals, so the
--     next report for any September period that was already signed off will show a
--     higher collected total. That is correct: the money WAS collected.
--   * Once Daraja Pull is registered, a sweep of 2026-09-11..15 will find these
--     receipts at Daraja and mark the mpesa_reconciliation_entry rows MATCHED.
-- ============================================================================