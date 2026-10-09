-- =============================================================================
-- System (maintenance) fees: terms per company, the platform's register of what each
-- investor owes and has paid, and the fee standing of each agreement.
-- Owner decisions 2026-10-09.
--
-- Terms: 3% of hotspot income (hotspot includes TV, net of refunds) plus KSh 25 for each
--        PPPoE customer who paid in the month. The same for every company today, kept per
--        company so they can be adjusted. Due on the 10th, service suspended on the 15th.
-- Register: platform_fee_entries. One CHARGE per month-end statement, one PAYMENT per
--        payment recorded by a system administrator. Append-only: a mistake is corrected
--        with an ADJUSTMENT, never by editing. Balance = sum of the amounts.
-- Standing: investor_agreements.fee_status (GOOD, DUE, OVERDUE, SUSPENDED), kept by the
--        application once a day and after each payment.
--
-- The register is the platform's own book, read across companies by system administrators;
-- it joins the investor tables when row security reaches them.
-- Additive and idempotent.
-- =============================================================================

ALTER TABLE tenant_settings
    ADD COLUMN IF NOT EXISTS hotspot_fee_percent    numeric(5,2)  NOT NULL DEFAULT 3,
    ADD COLUMN IF NOT EXISTS pppoe_fee_per_customer numeric(12,2) NOT NULL DEFAULT 25,
    ADD COLUMN IF NOT EXISTS fee_due_day            smallint      NOT NULL DEFAULT 10,
    ADD COLUMN IF NOT EXISTS fee_suspend_day        smallint      NOT NULL DEFAULT 15,
    ADD COLUMN IF NOT EXISTS suspended_reason       varchar(40);

ALTER TABLE investor_agreements
    ADD COLUMN IF NOT EXISTS fee_status    varchar(20) NOT NULL DEFAULT 'GOOD',
    ADD COLUMN IF NOT EXISTS fee_status_at timestamp;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_tenant_settings_fee_terms') THEN
        ALTER TABLE tenant_settings ADD CONSTRAINT chk_tenant_settings_fee_terms
            CHECK (hotspot_fee_percent BETWEEN 0 AND 100
               AND pppoe_fee_per_customer >= 0
               AND fee_due_day BETWEEN 1 AND 27
               AND fee_suspend_day BETWEEN 2 AND 28
               AND fee_suspend_day > fee_due_day);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_investor_agreements_fee_status') THEN
        ALTER TABLE investor_agreements ADD CONSTRAINT chk_investor_agreements_fee_status
            CHECK (fee_status IN ('GOOD', 'DUE', 'OVERDUE', 'SUSPENDED'));
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS platform_fee_entries (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id         uuid NOT NULL REFERENCES companies(id),
    investor_id       uuid NOT NULL REFERENCES investors(id),
    agreement_id      uuid NOT NULL REFERENCES investor_agreements(id),
    snapshot_id       uuid REFERENCES investor_billing_snapshots(id),
    entry_type        varchar(20)   NOT NULL CHECK (entry_type IN ('CHARGE', 'PAYMENT', 'ADJUSTMENT')),
    -- positive adds to what is owed, negative reduces it
    amount            numeric(14,2) NOT NULL CHECK (amount <> 0),
    period_year_month varchar(7),
    due_date          date,
    suspend_date      date,
    reference         varchar(100),
    method            varchar(30),
    notes             text,
    created_by        varchar(100),
    created_at        timestamp NOT NULL DEFAULT now(),
    CONSTRAINT chk_platform_fee_charge  CHECK (entry_type <> 'CHARGE'
        OR (amount > 0 AND snapshot_id IS NOT NULL AND due_date IS NOT NULL AND suspend_date IS NOT NULL)),
    CONSTRAINT chk_platform_fee_payment CHECK (entry_type <> 'PAYMENT' OR amount < 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_platform_fee_charge_per_statement
    ON platform_fee_entries (snapshot_id) WHERE entry_type = 'CHARGE';
CREATE INDEX IF NOT EXISTS idx_platform_fee_entries_agreement ON platform_fee_entries (agreement_id, created_at);
CREATE INDEX IF NOT EXISTS idx_platform_fee_entries_tenant ON platform_fee_entries (tenant_id);

DROP TRIGGER IF EXISTS trg_platform_fee_entries_append_only ON platform_fee_entries;
CREATE TRIGGER trg_platform_fee_entries_append_only
    BEFORE UPDATE OR DELETE ON platform_fee_entries
    FOR EACH ROW EXECUTE FUNCTION app.forbid_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT ON platform_fee_entries TO ibs_app;
    END IF;
END $$;
