-- ============================================================================
-- Give mpesa_reconciliation_entry a company CODE, and backfill what can be resolved.
--
-- Why: the sweep pulls each company's shortcode with that company's own credentials
-- (DarajaReconciliationService.pullTransactionsForWindow), but then flattened every
-- company's transactions into one list and matched them globally. Entries were written
-- with no owner at all, and ReconciliationDayService.safaricomCheck counted them by
-- reconciliation_date alone. So once Bedak registered its shortcode, Adrinold would
-- read CONFIRMED while Adrinold's own Pull was still dead -- a cross-tenant false
-- assurance, which is the one failure mode a multi-tenant ledger must not have.
--
-- tenant_id already exists on this table (V2026093003, via parent_links from
-- trigger_payments.checkout_request_id) and is maintained by trg_inherit_tenant.
-- company_id is the CODE, because that is what the finance reporting layer filters
-- on -- every other finance table stores the code in a varchar(50) column.
--
-- Backfill sources, cheapest first. Rows that match none keep NULL and are reported
-- by the sweep's warning; nothing is guessed.
--
-- Rollback: ALTER TABLE mpesa_reconciliation_entry DROP COLUMN company_id;
--           DROP INDEX idx_mpesa_reconciliation_entry_company;
-- ============================================================================

ALTER TABLE mpesa_reconciliation_entry
    ADD COLUMN IF NOT EXISTS company_id character varying(50);

-- 1. Hotspot: the receipt belongs to a trigger_payment, which carries the company code.
UPDATE mpesa_reconciliation_entry e
   SET company_id = tp.company_id
  FROM trigger_payments tp
 WHERE e.company_id IS NULL
   AND btrim(COALESCE(e.receipt_no, '')) <> ''
   AND tp.mpesa_receipt = e.receipt_no
   AND tp.company_id IS NOT NULL
   AND btrim(tp.company_id) <> '';

-- 2. PPPoE: through the payment's subscription account.
UPDATE mpesa_reconciliation_entry e
   SET company_id = pa.company_id
  FROM pppoe_payments p
  JOIN pppoe_subscriptions s ON s.id = p.subscription_id
  JOIN pppoe_accounts pa ON pa.id = s.account_id
 WHERE e.company_id IS NULL
   AND btrim(COALESCE(e.receipt_no, '')) <> ''
   AND p.mpesa_receipt = e.receipt_no
   AND pa.company_id IS NOT NULL
   AND btrim(pa.company_id) <> '';

-- The reporting layer's filter: entries for one company on one day.
CREATE INDEX IF NOT EXISTS idx_mpesa_reconciliation_entry_company
    ON mpesa_reconciliation_entry (company_id, reconciliation_date);

-- Attribution audit. NOT NULL would fail here, and a settlement that cannot be
-- attributed still has to be recorded, so this is a signal rather than a constraint.
DO $$
DECLARE
    unattributed bigint;
BEGIN
    SELECT count(*) INTO unattributed
      FROM mpesa_reconciliation_entry WHERE company_id IS NULL;
    IF unattributed > 0 THEN
        RAISE WARNING
            'mpesa_reconciliation_entry: % row(s) have no resolvable company and will not be '
            'attributed to a tenant. They are excluded from per-company reconciliation reporting.',
            unattributed;
    ELSE
        RAISE NOTICE 'mpesa_reconciliation_entry: every row attributed to a company.';
    END IF;
END;
$$;