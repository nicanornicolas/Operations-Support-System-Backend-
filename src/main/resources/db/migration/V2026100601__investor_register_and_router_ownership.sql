-- Investor structure (playbook section 14; owner decisions 2026-10-06).
--
-- Before: an investor was a bare id. Nothing could create an agreement, a charge rule or a
-- router-ownership row, and nothing stopped two investors owning one router at once.
-- After:
--   investors            the register (platform table: an investor may work with several companies)
--   company_investors    which investor works with which company
--   investor_agreements  must belong to a linked (company, investor) pair
--   router_ownership_history
--                        points at the MikroTik (network_device, the id payments carry), at its
--                        agreement and that agreement's investor; one owner per router at a time
--   investor_billing_snapshots
--                        one per agreement and month
--   account_postings     carries the agreement next to the investor
--
-- The four investor tables are empty on production (checked 2026-10-06); the migration
-- refuses to run otherwise.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM investor_agreements)
       OR EXISTS (SELECT 1 FROM router_ownership_history)
       OR EXISTS (SELECT 1 FROM investor_billing_snapshots) THEN
        RAISE EXCEPTION 'investor tables are not empty: agreements=%, ownership=%, snapshots=%. Register these investors first, then re-run.',
            (SELECT count(*) FROM investor_agreements),
            (SELECT count(*) FROM router_ownership_history),
            (SELECT count(*) FROM investor_billing_snapshots);
    END IF;
END $$;

-- 1. The register ------------------------------------------------------------------------
CREATE SEQUENCE IF NOT EXISTS investor_code_seq;
CREATE SEQUENCE IF NOT EXISTS investor_agreement_code_seq;

CREATE TABLE investors (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code         varchar(20)  NOT NULL UNIQUE
                 DEFAULT ('INV-' || lpad(nextval('investor_code_seq')::text, 6, '0'))
                 CHECK (code ~ '^INV-[0-9]{6,}$'),
    legal_name   varchar(160) NOT NULL,
    contact_name varchar(120),
    phone        varchar(30),
    email        varchar(160),
    notes        text,
    status       varchar(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'RETIRED')),
    created_by   varchar(100),
    created_at   timestamp    NOT NULL DEFAULT now(),
    updated_at   timestamp    NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_investors_legal_name ON investors (lower(legal_name));

COMMENT ON TABLE investors IS 'Platform table: investor register. No company column; companies reach it through company_investors.';

-- 2. Investor <-> company ----------------------------------------------------------------
CREATE TABLE company_investors (
    tenant_id   uuid        NOT NULL REFERENCES companies (id),
    investor_id uuid        NOT NULL REFERENCES investors (id),
    status      varchar(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'ENDED')),
    since       date        NOT NULL DEFAULT current_date,
    created_by  varchar(100),
    created_at  timestamp   NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, investor_id)
);
CREATE INDEX idx_company_investors_investor ON company_investors (investor_id);

-- 3. Agreements belong to a linked pair --------------------------------------------------
ALTER TABLE investor_agreements
    ALTER COLUMN tenant_id SET NOT NULL,
    ADD CONSTRAINT fk_investor_agreements_company_investor
        FOREIGN KEY (tenant_id, investor_id) REFERENCES company_investors (tenant_id, investor_id),
    ADD CONSTRAINT uq_investor_agreements_tenant_id_investor UNIQUE (tenant_id, id, investor_id),
    ADD CONSTRAINT chk_investor_agreements_dates
        CHECK (effective_end_date IS NULL OR effective_end_date >= effective_start_date);

ALTER TABLE revenue_share_rules
    ALTER COLUMN tenant_id SET NOT NULL,
    ADD CONSTRAINT chk_revenue_share_rules_rate CHECK (rate_value >= 0);

-- 4. Router ownership --------------------------------------------------------------------
-- router_id is the MikroTik (network_device.id): the id every payment carries in the ledger.
-- It used to point at network_routers, which most MikroTiks have no row in.
DROP TRIGGER IF EXISTS trg_inherit_tenant ON router_ownership_history;
CREATE TRIGGER trg_inherit_tenant BEFORE INSERT OR UPDATE ON router_ownership_history
    FOR EACH ROW EXECUTE FUNCTION app.inherit_tenant_from_parent('network_device', 'id', 'router_id');

ALTER TABLE router_ownership_history
    DROP CONSTRAINT IF EXISTS fk_router_ownership_history_router_id_tenant,
    ALTER COLUMN tenant_id    SET NOT NULL,
    ALTER COLUMN agreement_id SET NOT NULL,
    ADD COLUMN created_by varchar(100),
    ADD COLUMN ended_by   varchar(100),
    ADD CONSTRAINT fk_router_ownership_history_device_tenant
        FOREIGN KEY (tenant_id, router_id) REFERENCES network_device (tenant_id, id),
    ADD CONSTRAINT fk_router_ownership_history_agreement
        FOREIGN KEY (tenant_id, agreement_id, investor_id)
        REFERENCES investor_agreements (tenant_id, id, investor_id),
    ADD CONSTRAINT chk_router_ownership_history_dates CHECK (end_date IS NULL OR end_date > start_date);

CREATE INDEX idx_router_ownership_history_router   ON router_ownership_history (router_id, start_date);
CREATE INDEX idx_router_ownership_history_investor ON router_ownership_history (investor_id);
-- at most one open-ended owner per router
CREATE UNIQUE INDEX uq_router_ownership_history_current ON router_ownership_history (router_id) WHERE end_date IS NULL;

-- One owner per router at a time, for any pair of periods. (An exclusion constraint would
-- need the btree_gist extension, which is not installed; the lock makes this check safe
-- when two assignments for the same router arrive together.)
CREATE OR REPLACE FUNCTION app.router_single_owner() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('router_ownership_history'), NEW.router_id::int);
    IF EXISTS (
        SELECT 1 FROM public.router_ownership_history o
         WHERE o.router_id = NEW.router_id
           AND o.id <> NEW.id
           AND tsrange(o.start_date, o.end_date) && tsrange(NEW.start_date, NEW.end_date)
    ) THEN
        RAISE EXCEPTION 'router % already has an owner in that period', NEW.router_id
            USING ERRCODE = 'exclusion_violation', CONSTRAINT = 'router_single_owner';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_router_single_owner BEFORE INSERT OR UPDATE OF router_id, start_date, end_date
    ON router_ownership_history FOR EACH ROW EXECUTE FUNCTION app.router_single_owner();

-- 5. Snapshots: one per agreement and month ----------------------------------------------
-- (was one per company, investor and month, which loses the second agreement of an investor
-- who has two router groups on different terms in one company)
DROP INDEX IF EXISTS uq_investor_period;
ALTER TABLE investor_billing_snapshots
    ALTER COLUMN tenant_id SET NOT NULL,
    ADD COLUMN agreement_id uuid NOT NULL,
    ADD CONSTRAINT fk_investor_billing_snapshots_agreement
        FOREIGN KEY (tenant_id, agreement_id, investor_id)
        REFERENCES investor_agreements (tenant_id, id, investor_id),
    ADD CONSTRAINT uq_investor_billing_snapshots_agreement_period
        UNIQUE (tenant_id, agreement_id, period_year_month);

-- 6. Ledger entries carry the agreement next to the investor -----------------------------
ALTER TABLE account_postings ADD COLUMN investor_agreement_id uuid;
CREATE INDEX idx_account_postings_investor ON account_postings (tenant_id, investor_id, occurred_at)
    WHERE investor_id IS NOT NULL;
ALTER TABLE account_postings
    ADD CONSTRAINT fk_account_postings_investor FOREIGN KEY (investor_id) REFERENCES investors (id) NOT VALID;
ALTER TABLE account_postings VALIDATE CONSTRAINT fk_account_postings_investor;

-- 7. An investor account points at the register ------------------------------------------
ALTER TABLE users
    ADD CONSTRAINT fk_users_investor FOREIGN KEY (investor_id) REFERENCES investors (id) NOT VALID;
ALTER TABLE users VALIDATE CONSTRAINT fk_users_investor;
