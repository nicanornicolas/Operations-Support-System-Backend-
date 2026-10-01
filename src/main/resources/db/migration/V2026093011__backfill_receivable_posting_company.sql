-- ============================================================================
-- Backfill account_postings.company_id on M-Pesa receivable (1110) rows.
--
-- Why: the Payments Ledger projects 1110 debits and scopes them with
--   AND (p.company IS NULL OR ap.company_id = p.company)
-- (PaymentsReceivedService.PAYMENTS_CTE). A posting with a NULL company_id is
-- therefore invisible the moment the UI is scoped to a company -- the row exists,
-- the money is real, and the ledger shows nothing. That is the §19 display gap.
--
-- Why the rows are NULL: they predate the company-aware posting columns. Measured
-- on the dev database before writing this migration:
--   MPESA_HOTSPOT  15 rows,  0 NULL company  (2026-09-24 .. 09-26, post-tenancy)
--   MPESA_RECEIPT  23 rows, 23 NULL company  (2026-09-11 .. 09-15, pre-tenancy)
-- so this is a historical gap, not a live stamping bug -- CommercialReconciliationEngine
-- does pass companyId in its FinancialDimensions today.
--
-- Resolution mirrors the paths the posting code already uses:
--   MPESA_HOTSPOT / MPESA_TV -> trigger_payments.company_id (already a company code)
--   MPESA_RECEIPT            -> payment_gateway_events.checkout_request_id
--                               -> payment_intents.company_id (uuid) -> companies.code
--
-- Only NULLs are touched, and only where a source row actually resolves: a posting
-- whose source cannot be found keeps its NULL rather than being stamped with a guess.
-- Those leftovers are reported by the startup validator, which warns and never throws.
--
-- Rollback: no data is destroyed -- the previous value was NULL.
--   UPDATE account_postings SET company_id = NULL
--    WHERE account_code = '1110' AND source_type IN ('MPESA_HOTSPOT','MPESA_TV','MPESA_RECEIPT','MPESA_PPPOE');
-- ============================================================================

-- 1. Hotspot / TV: source_id is the trigger_payments id, and its company_id is
--    already stored as a company code, so this is a straight copy.
UPDATE account_postings ap
   SET company_id = tp.company_id
  FROM trigger_payments tp
 WHERE ap.account_code = '1110'
   AND ap.company_id IS NULL
   AND ap.source_type IN ('MPESA_HOTSPOT', 'MPESA_TV')
   AND tp.id = ap.source_id
   AND tp.company_id IS NOT NULL
   AND tp.company_id <> '';

-- 2. M-Pesa receipt (the Daraja auto-heal path): source_id is a payment_gateway_events
--    id, which carries no company of its own. Reach the company through the checkout
--    request that settled it.
UPDATE account_postings ap
   SET company_id = c.code
  FROM payment_gateway_events pge
  JOIN payment_intents pi ON pi.checkout_request_id = pge.checkout_request_id
  JOIN companies c ON c.id = pi.company_id
 WHERE ap.account_code = '1110'
   AND ap.company_id IS NULL
   AND ap.source_type = 'MPESA_RECEIPT'
   AND pge.id = ap.source_id
   AND c.code IS NOT NULL;

-- 3. PPPoE is deliberately NOT backfilled here.
--    pppoe_payments.account_id is an unconstrained bigint while pppoe_accounts.id is a
--    uuid, so the join the posting code uses (DarajaReconciliationService.pppoeDimensions
--    reads payment.getAccount().getCompanyId()) cannot be reproduced in SQL without
--    guessing. Casting a uuid to bigint to force a match risks stamping a posting with
--    ANOTHER tenant's company code, which is strictly worse than leaving it NULL for the
--    startup validator to report. There are no MPESA_PPPOE 1110 rows in the dev database
--    to backfill either. Fix the column type in a separate migration, then backfill.

-- 4. Index for the startup validator's "still unresolved" probe.
CREATE INDEX IF NOT EXISTS idx_account_postings_null_company
    ON account_postings (account_code)
    WHERE company_id IS NULL;
