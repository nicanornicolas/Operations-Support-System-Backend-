-- =============================================================================
-- V2026091302: Add reconciliation audit columns
--   Brings the payer profile (phone / customer / service) into
--   mpesa_reconciliation_entry so the audit grid can show who paid what — the
--   data is populated by DarajaReconciliationService during the next sweep.
--
--   Defensive: the host table lives in an external baseline (it is NOT created
--   by a repo migration), so the ALTER only runs when the table exists. Column
--   guards (IF NOT EXISTS) make the migration safe to re-run.
-- =============================================================================

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'mpesa_reconciliation_entry') THEN
        ALTER TABLE mpesa_reconciliation_entry
            ADD COLUMN IF NOT EXISTS phone_number VARCHAR(30),
            ADD COLUMN IF NOT EXISTS customer_name VARCHAR(120),
            ADD COLUMN IF NOT EXISTS service_type VARCHAR(20);
    END IF;
END $$;