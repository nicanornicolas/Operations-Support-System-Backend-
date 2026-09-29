-- Close the gaps between the JPA entities and production's hand-built schema, found by
-- comparing a Hibernate-generated model against a copy of production (2026-09-28):
--   1. refunds           missing (V43 exists on disk but was never run on production)
--   2. invoices          legacy hand-built shape (idxno PK, package_id bigint, no customer_id);
--                        V63's CREATE TABLE IF NOT EXISTS was a no-op there
--   3. pppoe_packages    no max_devices (no migration ever created it)
-- Idempotent and self-guarding: a no-op on databases built from the migrations, and it never
-- drops a table that holds rows.

-- 1. refunds — same definition as V43
CREATE TABLE IF NOT EXISTS refunds (
    id UUID PRIMARY KEY,
    customer_id UUID NOT NULL,
    amount DECIMAL(19,2) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    account_code VARCHAR(50),
    station_id VARCHAR(50),
    company_id VARCHAR(50),
    created_at TIMESTAMP NOT NULL,
    processed_at TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_refunds_customer_id ON refunds(customer_id);
CREATE INDEX IF NOT EXISTS idx_refunds_company_id ON refunds(company_id);
CREATE INDEX IF NOT EXISTS idx_refunds_status ON refunds(status);

-- 2. invoices — replace the legacy shape with V63's, only while it is empty
DO $$
DECLARE
    legacy boolean;
    n      bigint;
BEGIN
    SELECT EXISTS (SELECT 1 FROM information_schema.columns
                    WHERE table_schema = current_schema() AND table_name = 'invoices' AND column_name = 'idxno')
       AND NOT EXISTS (SELECT 1 FROM information_schema.columns
                    WHERE table_schema = current_schema() AND table_name = 'invoices' AND column_name = 'id')
      INTO legacy;
    IF NOT legacy THEN
        RETURN;
    END IF;
    EXECUTE 'SELECT count(*) FROM invoices' INTO n;
    IF n > 0 THEN
        RAISE EXCEPTION 'invoices has the legacy shape and % row(s); migrate them by hand before this migration (nothing changed)', n;
    END IF;
    DROP TABLE invoices;
    RAISE NOTICE 'invoices: empty legacy table replaced with the V63 shape';
END $$;

CREATE TABLE IF NOT EXISTS invoices (
    id                  BIGSERIAL PRIMARY KEY,
    invoice_number      VARCHAR(50) UNIQUE NOT NULL,
    company_id          VARCHAR(50) NOT NULL,
    customer_id         UUID NOT NULL,
    customer_idxno      BIGINT,
    subscription_id     UUID,
    package_id          UUID,
    package_name        VARCHAR(100) NOT NULL,
    amount              NUMERIC(19,2) NOT NULL,
    tax_amount          NUMERIC(19,2) DEFAULT 0.00,
    status              VARCHAR(30) NOT NULL DEFAULT 'UNPAID', -- UNPAID | PAID | OVERDUE | CANCELLED
    due_date            DATE NOT NULL,
    paid_at             TIMESTAMP WITH TIME ZONE,
    payment_reference   VARCHAR(100),
    created_by_username VARCHAR(100),
    created_at          TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);
-- V63 indexes, plus the two V2026092601 adds, so every database ends identical
CREATE INDEX IF NOT EXISTS idx_invoices_company_status ON invoices(company_id, status);
CREATE INDEX IF NOT EXISTS idx_invoices_due_date       ON invoices(due_date);
CREATE INDEX IF NOT EXISTS idx_invoices_customer       ON invoices(customer_id);
CREATE INDEX IF NOT EXISTS idx_invoices_company_id     ON invoices(company_id);
CREATE INDEX IF NOT EXISTS idx_invoices_customer_idxno ON invoices(customer_idxno);

-- 3. pppoe_packages.max_devices — entity default is 1
ALTER TABLE pppoe_packages ADD COLUMN IF NOT EXISTS max_devices INTEGER NOT NULL DEFAULT 1;

-- 4. pppoe_accounts.station_id varchar -> bigint (stations.idxno), as V54 intended; V54 never ran
--    on production. Unlike V54 it refuses rather than nulling a non-numeric value.
DO $$
DECLARE
    bad bigint;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                    WHERE table_schema = current_schema() AND table_name = 'pppoe_accounts'
                      AND column_name = 'station_id' AND data_type IN ('character varying', 'text')) THEN
        RETURN;
    END IF;
    SELECT count(*) INTO bad FROM pppoe_accounts
     WHERE station_id IS NOT NULL AND btrim(station_id) <> '' AND btrim(station_id) !~ '^[0-9]+$';
    IF bad > 0 THEN
        RAISE EXCEPTION 'pppoe_accounts.station_id has % non-numeric value(s); map them to stations.idxno first (nothing changed)', bad;
    END IF;
    ALTER TABLE pppoe_accounts
        ALTER COLUMN station_id TYPE BIGINT USING NULLIF(btrim(station_id), '')::BIGINT;
    CREATE INDEX IF NOT EXISTS idx_pppoe_accounts_station_id ON pppoe_accounts(station_id);
END $$;
