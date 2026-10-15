-- =============================================================================
-- Collecting the system fee (owner decision 2026-10-12).
-- Additive and safe to run more than once.
--
--   platform_settings               what the platform itself is set up with. Everyone may read
--                                   it; only platform scope (a system administrator working on
--                                   "all companies") may change it. The general app_settings
--                                   table will not do: a company's own staff can edit that one,
--                                   and the account the fee is paid into must not be theirs to
--                                   change.
--   platform_fee_payment_requests   one row per "Pay now" prompt sent to a phone. It belongs to
--                                   the paying company; the investor it concerns may read it.
--                                   The money itself is recorded in platform_fee_entries once
--                                   Safaricom confirms it.
--
-- The account the fee is paid into is the setting 'fees.receiving-account-id': the id of a
-- payment_accounts row. It is set from the System fees screen, not here, so that it can move
-- from one paybill, till or bank account to another without a release.
-- =============================================================================

CREATE TABLE IF NOT EXISTS platform_settings (
    key         varchar(100) PRIMARY KEY,
    value       text,
    updated_by  varchar(100),
    updated_at  timestamp NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS platform_fee_payment_requests (
    id                   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id            uuid NOT NULL REFERENCES companies(id),
    investor_id          uuid NOT NULL REFERENCES investors(id),
    agreement_id         uuid NOT NULL REFERENCES investor_agreements(id),
    amount               numeric(14,2) NOT NULL CHECK (amount > 0),
    phone                varchar(20) NOT NULL,
    payment_account_id   uuid NOT NULL,
    short_code           varchar(50) NOT NULL,
    checkout_request_id  varchar(100),
    merchant_request_id  varchar(100),
    status               varchar(20) NOT NULL DEFAULT 'PENDING',
    result_code          integer,
    result_description   text,
    receipt              varchar(50),
    requested_by         varchar(100),
    created_at           timestamp NOT NULL DEFAULT now(),
    last_checked_at      timestamp,
    completed_at         timestamp,
    CONSTRAINT chk_platform_fee_payment_request_status
        CHECK (status IN ('PENDING', 'PAID', 'FAILED', 'UNCONFIRMED'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_platform_fee_payment_request_checkout
    ON platform_fee_payment_requests (checkout_request_id) WHERE checkout_request_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_platform_fee_payment_request_agreement
    ON platform_fee_payment_requests (agreement_id, created_at);
CREATE INDEX IF NOT EXISTS idx_platform_fee_payment_request_open
    ON platform_fee_payment_requests (created_at) WHERE status IN ('PENDING', 'UNCONFIRMED');

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE ON platform_fee_payment_requests TO ibs_app;
        GRANT SELECT, INSERT, UPDATE ON platform_settings TO ibs_app;

        ALTER TABLE platform_settings ENABLE ROW LEVEL SECURITY;
        ALTER TABLE platform_settings FORCE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS platform_settings_read ON platform_settings;
        DROP POLICY IF EXISTS platform_settings_insert ON platform_settings;
        DROP POLICY IF EXISTS platform_settings_update ON platform_settings;
        CREATE POLICY platform_settings_read ON platform_settings FOR SELECT TO ibs_app USING (true);
        CREATE POLICY platform_settings_insert ON platform_settings FOR INSERT TO ibs_app
            WITH CHECK ((SELECT app.is_platform()));
        CREATE POLICY platform_settings_update ON platform_settings FOR UPDATE TO ibs_app
            USING ((SELECT app.is_platform())) WITH CHECK ((SELECT app.is_platform()));
    END IF;
END $$;

CALL app.secure_tenant_table('platform_fee_payment_requests');
CALL app.allow_investor_read('platform_fee_payment_requests', 'investor_id');
