-- =============================================================================
-- The standing company agreement (owner decision 2026-10-12).
-- Additive and safe to run more than once.
--
-- Until now the system fee was charged only where a router was held under an investor
-- agreement, so a company running its own routers paid nothing. Every company now has one
-- standing agreement of its own, with the company itself as the payer: it covers whatever is
-- not held under an investor agreement. An investor agreement takes its routers out of it.
--
--   investors.kind             INVESTOR (a real investor) | COMPANY (a company's own account)
--   investors.own_company_id   the company a COMPANY account stands for; one per company
--   investor_agreements.kind   INVESTOR | COMPANY; at most one active COMPANY agreement per company
--
-- The accounts and agreements themselves are created by the application
-- (CompanyAgreementService), which runs at start of each month-end run and every night.
-- =============================================================================

ALTER TABLE investors ADD COLUMN IF NOT EXISTS kind varchar(20) NOT NULL DEFAULT 'INVESTOR';
ALTER TABLE investors ADD COLUMN IF NOT EXISTS own_company_id uuid REFERENCES companies(id);
ALTER TABLE investor_agreements ADD COLUMN IF NOT EXISTS kind varchar(20) NOT NULL DEFAULT 'INVESTOR';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_investors_kind') THEN
        ALTER TABLE investors ADD CONSTRAINT chk_investors_kind
            CHECK (kind IN ('INVESTOR', 'COMPANY') AND ((kind = 'COMPANY') = (own_company_id IS NOT NULL)));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_investor_agreements_kind') THEN
        ALTER TABLE investor_agreements ADD CONSTRAINT chk_investor_agreements_kind
            CHECK (kind IN ('INVESTOR', 'COMPANY'));
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_investors_own_company
    ON investors (own_company_id) WHERE own_company_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_investor_agreements_one_company_agreement
    ON investor_agreements (tenant_id) WHERE kind = 'COMPANY' AND status = 'ACTIVE';
