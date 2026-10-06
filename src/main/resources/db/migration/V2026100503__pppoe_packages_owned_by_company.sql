-- =============================================================================
-- V2026100503 — Tenancy D1: PPPoE packages are owned by a company (blueprint D-13).
--
--  * A package name is unique within a company, not across the platform: two companies
--    may both sell "Home 10 Mbps".
--  * A subscription can only point at a package of its own company (company-aware key,
--    same pattern as V2026093007).
--
-- The company column itself (tenant_id) and the trigger that fills it from the session
-- already exist. Rows without a company are left alone here: they must be assigned before
-- the column becomes mandatory (M6b).
--
-- Additive and idempotent.
-- =============================================================================

ALTER TABLE pppoe_packages DROP CONSTRAINT IF EXISTS pppoe_packages_name_key;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_pppoe_packages_tenant_name') THEN
        ALTER TABLE pppoe_packages ADD CONSTRAINT uq_pppoe_packages_tenant_name UNIQUE (tenant_id, name);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_pppoe_packages_tenant_id') THEN
        ALTER TABLE pppoe_packages ADD CONSTRAINT uq_pppoe_packages_tenant_id UNIQUE (tenant_id, id);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_pppoe_subscriptions_package_id_tenant') THEN
        ALTER TABLE pppoe_subscriptions ADD CONSTRAINT fk_pppoe_subscriptions_package_id_tenant
            FOREIGN KEY (tenant_id, package_id) REFERENCES pppoe_packages (tenant_id, id) NOT VALID;
    END IF;
END $$;

-- Validated only when today's rows already agree; otherwise the key still guards every new
-- or changed row and the mismatches are listed for a decision.
DO $$
DECLARE
    mismatched bigint;
BEGIN
    SELECT count(*) INTO mismatched
      FROM pppoe_subscriptions s
      JOIN pppoe_packages p ON p.id = s.package_id
     WHERE s.tenant_id IS NOT NULL AND p.tenant_id IS DISTINCT FROM s.tenant_id;
    IF mismatched = 0 THEN
        ALTER TABLE pppoe_subscriptions VALIDATE CONSTRAINT fk_pppoe_subscriptions_package_id_tenant;
        RAISE NOTICE 'pppoe packages: company-aware key validated';
    ELSE
        RAISE WARNING 'pppoe packages: % subscription(s) use a package of another company or of no company; key left NOT VALID', mismatched;
    END IF;
END $$;
