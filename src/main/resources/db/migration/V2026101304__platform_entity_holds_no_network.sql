-- =============================================================================
-- The Platform company holds only the platform's own books and payment accounts.
-- Additive and safe to run more than once.
--
-- Its ledger must show nothing but what companies and investors owe and pay the platform. A
-- station, router, package or customer created under it by mistake would start selling
-- internet into that ledger, and would be charged a system fee owed to itself. The database
-- refuses it whichever screen or job tries.
--
-- Payment accounts are deliberately not in the list: the platform's own paybill, till or bank
-- account is a payment account of the Platform company.
-- =============================================================================

CREATE OR REPLACE FUNCTION app.forbid_platform_entity() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.tenant_id IS NOT NULL AND EXISTS (
            SELECT 1 FROM companies WHERE id = NEW.tenant_id AND entity_type = 'PLATFORM_ENTITY') THEN
        RAISE EXCEPTION 'The Platform company holds only the platform''s own books and payment accounts: nothing can be added to % under it', TG_TABLE_NAME
            USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['stations', 'network_device', 'network_routers', 'net_packages', 'pppoe_packages',
                             'customers', 'subscribers', 'pppoe_accounts']
    LOOP
        IF to_regclass('public.' || t) IS NOT NULL AND EXISTS (
                SELECT 1 FROM information_schema.columns
                 WHERE table_schema = 'public' AND table_name = t AND column_name = 'tenant_id') THEN
            EXECUTE format('DROP TRIGGER IF EXISTS trg_%s_not_platform_entity ON %I', t, t);
            -- AFTER, so it sees the company the row ends up with once the stamping triggers have run
            EXECUTE format('CREATE TRIGGER trg_%s_not_platform_entity AFTER INSERT OR UPDATE OF tenant_id ON %I '
                    || 'FOR EACH ROW EXECUTE FUNCTION app.forbid_platform_entity()', t, t);
        END IF;
    END LOOP;
END $$;
