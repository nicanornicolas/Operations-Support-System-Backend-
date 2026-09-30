-- Align databases whose hand-built schema predates the JPA entities with the columns
-- the entities (and the dashboard/analytics queries) map. Idempotent and a no-op
-- where the schema already matches (entities are the schema of record):
--   Invoice        -> invoices.company_id, invoices.customer_idxno
--   PppoePayment   -> pppoe_payments.account_id is a FK to pppoe_accounts.id (uuid)
-- Found on the local dev DB, where these made /subscribers/hub, /dashboard/admin,
-- /analytics/unified and the operations cockpit fail.

ALTER TABLE invoices ADD COLUMN IF NOT EXISTS company_id varchar(50);
ALTER TABLE invoices ADD COLUMN IF NOT EXISTS customer_idxno bigint;

CREATE INDEX IF NOT EXISTS idx_invoices_company_id ON invoices (company_id);
CREATE INDEX IF NOT EXISTS idx_invoices_customer_idxno ON invoices (customer_idxno);

-- A bigint account_id cannot reference pppoe_accounts.id (uuid). Keep the old values
-- in account_id_legacy_bigint instead of dropping them, and add the uuid column the
-- entity writes.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = current_schema() AND table_name = 'pppoe_payments'
                 AND column_name = 'account_id' AND data_type <> 'uuid') THEN
        ALTER TABLE pppoe_payments RENAME COLUMN account_id TO account_id_legacy_bigint;
        -- An index on the old column keeps its name after the rename; move it aside so the
        -- CREATE INDEX IF NOT EXISTS below builds one on the new uuid column.
        ALTER INDEX IF EXISTS idx_pppoe_payments_account_id RENAME TO idx_pppoe_payments_account_id_legacy_bigint;
        ALTER TABLE pppoe_payments ADD COLUMN account_id uuid;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_pppoe_payments_account_id ON pppoe_payments (account_id);
