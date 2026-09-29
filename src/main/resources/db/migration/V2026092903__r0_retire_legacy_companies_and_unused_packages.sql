-- R0 cleanup (owner decisions 2026-09-26), done before any tenant_id backfill so
-- neither record can ever become a tenant:
--   * COMPANY-001 "Beesmart Legacy Alias" (old default fallback) merges into CMP-BSM-001.
--     Audited: it owns no rows in any company_id column, so the merge is a removal.
--   * CMPNSNSN "ikonex" was a dummy company; it is not the platform entity.
--   * The two seed pppoe_packages have zero subscriptions and are removed; packages
--     become tenant-owned in R1 (D-13) and are created through the normal workflow.
--
-- Self-guarding: a company that is still referenced anywhere is left in place with
-- a WARNING, never force-deleted, and every step is a no-op where the row is absent.

DO $$
DECLARE
  c        record;
  col      record;
  refs     bigint;
  blocked  boolean;
BEGIN
  FOR c IN SELECT id, code FROM companies WHERE code IN ('COMPANY-001', 'CMPNSNSN') LOOP
    blocked := false;
    FOR col IN
      SELECT cl.table_name, cl.data_type
      FROM information_schema.columns cl
      JOIN information_schema.tables tb USING (table_schema, table_name)
      WHERE cl.table_schema = 'public' AND cl.column_name = 'company_id' AND tb.table_type = 'BASE TABLE'
    LOOP
      IF col.data_type = 'uuid' THEN
        EXECUTE format('SELECT count(*) FROM public.%I WHERE company_id = $1', col.table_name)
          INTO refs USING c.id;
      ELSE
        EXECUTE format('SELECT count(*) FROM public.%I WHERE lower(btrim(company_id)) = lower(btrim($1))', col.table_name)
          INTO refs USING c.code;
      END IF;
      IF refs > 0 THEN
        RAISE WARNING 'R0 cleanup: % still referenced by % row(s) in %; not removed', c.code, refs, col.table_name;
        blocked := true;
      END IF;
    END LOOP;

    IF NOT blocked THEN
      BEGIN
        DELETE FROM companies WHERE id = c.id;
        RAISE NOTICE 'R0 cleanup: removed company % (%)', c.code, c.id;
      EXCEPTION WHEN foreign_key_violation THEN
        RAISE WARNING 'R0 cleanup: % is referenced by a foreign key (%); not removed', c.code, SQLERRM;
      END;
    END IF;
  END LOOP;
END $$;

DO $$
DECLARE
  pkg uuid;
BEGIN
  FOREACH pkg IN ARRAY ARRAY['23aa0a2c-60d3-420f-bb2c-69a25020b2be',
                             '973e9398-cfd8-4030-a2e5-45b2b72f8221']::uuid[] LOOP
    IF EXISTS (SELECT 1 FROM pppoe_subscriptions WHERE package_id = pkg) THEN
      RAISE WARNING 'R0 cleanup: pppoe package % has subscriptions; not removed', pkg;
      CONTINUE;
    END IF;
    BEGIN
      DELETE FROM pppoe_packages WHERE id = pkg;
    EXCEPTION WHEN foreign_key_violation THEN
      RAISE WARNING 'R0 cleanup: pppoe package % is referenced (%); not removed', pkg, SQLERRM;
    END;
  END LOOP;
END $$;
