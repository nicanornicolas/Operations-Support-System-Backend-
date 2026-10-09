-- =============================================================================
-- V2026100805 — remap customer-facing FKs from legacy "customers" table to
-- the canonical "users" table (customers = users with role='05').
--
-- PRODUCTION SAFETY: every DDL call is wrapped in an EXCEPTION block so a
-- missing privilege or non-owner connection can NOT abort the migration.
-- PL/pgSQL + information_schema probes make every operation conditional.
-- No-ops cleanly when:
--   * tables / columns are absent
--   * correct FKs already exist (only stale ones are dropped)
--   * users.tenant_id or child.tenant_id columns missing
--       → tenant-style FK step skipped (plain FK still applied)
--   * orphan rows → VALIDATE skipped with WARNING, FK stays NOT VALID
--       (all *new* writes are still enforced; we never destroy old data)
--
-- Idempotent: safe to re-run N times with identical result.
--
-- Context: DATA_CONFLICT on ticket creation (FK to customers.idxno while
-- customers contained 0 rows) plus Flyway version conflict at V2026100402.
-- =============================================================================

DO $$
DECLARE
    -- child table, FK column, parent table, parent PK, on-delete action
    rewrite text[][] := ARRAY[
        ['tickets',          'customer_id',         'users', 'idxno', 'NO ACTION'],
        ['tickets',          'creator_customer_id', 'users', 'idxno', 'NO ACTION'],
        ['ticket_comments',  'author_customer_id',  'users', 'idxno', 'NO ACTION'],
        ['customer_devices', 'customer_idxno',      'users', 'idxno', 'NO ACTION']
    ];
    i int;
    child text; ccol text; parent text; pkey text; act text;
    plain_name text; tenant_name text; parent_tenant_uq text;
    fk_rec record;
    has_child  boolean;
    has_parent boolean;
    has_ccol   boolean;
    has_pkey   boolean;
    has_child_tenant  boolean;
    has_parent_tenant boolean;
    orphans bigint;
    on_del_clause text;
    priv_ok boolean;
BEGIN
    -- -------------------------------------------------------------------------
    -- 0) Prerequisite: parent-side UNIQUE(tenant_id, idxno) is needed before
    --    any composite tenant FK can be created. Idempotent; wrapped.
    -- -------------------------------------------------------------------------
    IF to_regclass('public.users') IS NOT NULL
       AND EXISTS (
           SELECT 1 FROM information_schema.columns
           WHERE table_schema='public' AND table_name='users' AND column_name='tenant_id'
       ) THEN
        parent_tenant_uq := 'uq_users_tenant_idxno';
        IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = parent_tenant_uq) THEN
            BEGIN
                EXECUTE format('ALTER TABLE public.users ADD CONSTRAINT %I UNIQUE (tenant_id, idxno)', parent_tenant_uq);
                RAISE NOTICE 'V2026100805: added parent UNIQUE users(tenant_id, idxno) [%]', parent_tenant_uq;
            EXCEPTION WHEN OTHERS THEN
                RAISE WARNING 'V2026100805: SKIP parent UNIQUE on users(tenant_id, idxno): %', SQLERRM;
            END;
        END IF;
    END IF;

    FOR i IN 1 .. array_length(rewrite, 1) LOOP
        child   := rewrite[i][1];
        ccol    := rewrite[i][2];
        parent  := rewrite[i][3];
        pkey    := rewrite[i][4];
        act     := rewrite[i][5];

        has_child  := to_regclass('public.' || child)  IS NOT NULL;
        has_parent := to_regclass('public.' || parent) IS NOT NULL;
        has_ccol   := EXISTS (SELECT 1 FROM information_schema.columns
                              WHERE table_schema='public' AND table_name=child AND column_name=ccol);
        has_pkey   := EXISTS (SELECT 1 FROM information_schema.columns
                              WHERE table_schema='public' AND table_name=parent AND column_name=pkey);

        IF NOT (has_child AND has_parent AND has_ccol AND has_pkey) THEN
            RAISE NOTICE 'V2026100805: SKIP %.% [shape mismatch: childtbl=% partbl=% col=% pk=%]',
                child, ccol, has_child, has_parent, has_ccol, has_pkey;
            CONTINUE;
        END IF;

        has_child_tenant  := EXISTS (SELECT 1 FROM information_schema.columns
                                      WHERE table_schema='public' AND table_name=child  AND column_name='tenant_id');
        has_parent_tenant := EXISTS (SELECT 1 FROM information_schema.columns
                                      WHERE table_schema='public' AND table_name=parent AND column_name='tenant_id');

        plain_name  := left(child || '_' || ccol || '_fkey', 63);
        tenant_name := left('fk_' || child || '_' || ccol || '_tenant', 63);

        -- ---------------------------------------------------------------------
        -- 1) DROP every FK whose resolution path traces to customers.idxno.
        --    We discover by info-schema probe, not name-match → robust.
        -- ---------------------------------------------------------------------
        FOR fk_rec IN
            SELECT tc.constraint_name::text AS name
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kcu
              ON tc.constraint_name = kcu.constraint_name
             AND tc.table_schema = kcu.table_schema
            JOIN information_schema.constraint_column_usage ccu
              ON tc.constraint_name = ccu.constraint_name
             AND tc.table_schema = ccu.table_schema
            WHERE tc.constraint_type = 'FOREIGN KEY'
              AND tc.table_schema = 'public'
              AND tc.table_name   = child
              AND kcu.column_name = ccol
              AND ccu.table_name  = 'customers'
              AND ccu.column_name = 'idxno'
        LOOP
            BEGIN
                EXECUTE format('ALTER TABLE public.%I DROP CONSTRAINT %I', child, fk_rec.name);
                RAISE NOTICE 'V2026100805: DROPPED stale FK % on %.% → customers.idxno', fk_rec.name, child, ccol;
            EXCEPTION WHEN OTHERS THEN
                RAISE WARNING 'V2026100805: SKIP DROP stale FK % on %.%: %', fk_rec.name, child, ccol, SQLERRM;
            END;
        END LOOP;

        -- ---------------------------------------------------------------------
        -- 2) Plain single-column FK → users(pkey). CREATE IF NOT EXISTS style.
        -- ---------------------------------------------------------------------
        IF NOT EXISTS (
            SELECT 1 FROM information_schema.table_constraints tc
            WHERE tc.constraint_type = 'FOREIGN KEY'
              AND tc.table_schema='public' AND tc.table_name=child AND tc.constraint_name=plain_name
        ) THEN
            on_del_clause := CASE act
                WHEN 'CASCADE'  THEN 'ON DELETE CASCADE'
                WHEN 'SET NULL' THEN 'ON DELETE SET NULL'
                ELSE '' END;
            BEGIN
                EXECUTE format('ALTER TABLE public.%I ADD CONSTRAINT %I FOREIGN KEY (%I)
                                REFERENCES public.%I (%I) %s NOT VALID',
                               child, plain_name, ccol, parent, pkey, on_del_clause);
                RAISE NOTICE 'V2026100805: CREATED plain FK % on %.% → %.%', plain_name, child, ccol, parent, pkey;
            EXCEPTION WHEN OTHERS THEN
                RAISE WARNING 'V2026100805: SKIP create plain FK % on %.% → %.%: %',
                    plain_name, child, ccol, parent, pkey, SQLERRM;
            END;
        END IF;

        -- ---------------------------------------------------------------------
        -- 3) Tenant composite FK (tenant_id, ccol) → parent(tenant_id, pkey).
        --    Only attempted when both sides have a tenant_id column.
        -- ---------------------------------------------------------------------
        IF has_child_tenant AND has_parent_tenant THEN
            -- 3a) drop any pre-existing tenant FK by the canonical M6a name
            IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = tenant_name) THEN
                BEGIN
                    EXECUTE format('ALTER TABLE public.%I DROP CONSTRAINT %I', child, tenant_name);
                    RAISE NOTICE 'V2026100805: DROPPED prior tenant-FK % on %.% for parent-rewrite', tenant_name, child, ccol;
                EXCEPTION WHEN OTHERS THEN
                    RAISE WARNING 'V2026100805: SKIP DROP tenant-FK % on %.%: %', tenant_name, child, ccol, SQLERRM;
                END;
            END IF;

            on_del_clause := CASE act
                WHEN 'CASCADE'  THEN format('CASCADE (%I)', ccol)
                WHEN 'SET NULL' THEN format('SET NULL (%I)', ccol)
                ELSE 'NO ACTION' END;

            BEGIN
                EXECUTE format('ALTER TABLE public.%I ADD CONSTRAINT %I
                                FOREIGN KEY (tenant_id, %I)
                                REFERENCES public.%I (tenant_id, %I)
                                ON DELETE %s NOT VALID',
                               child, tenant_name, ccol, parent, pkey, on_del_clause);
                RAISE NOTICE 'V2026100805: CREATED tenant-FK % on %(tenant_id, %) → %(tenant_id, %)',
                    tenant_name, child, ccol, parent, pkey;
            EXCEPTION WHEN OTHERS THEN
                RAISE WARNING 'V2026100805: SKIP create tenant-FK % on %(tenant_id, %) → %: %',
                    tenant_name, child, ccol, parent, SQLERRM;
            END;
        ELSE
            RAISE NOTICE 'V2026100805: SKIP tenant-FK %.% [child.tenant_id=% parent.tenant_id=%]',
                child, ccol, has_child_tenant, has_parent_tenant;
        END IF;

        -- ---------------------------------------------------------------------
        -- 4) Orphan probe + optional VALIDATE. Orphan=0 → VALIDATE.
        --    Any error here is WARNING-only; migration must not abort.
        -- ---------------------------------------------------------------------
        BEGIN
            EXECUTE format('SELECT count(*) FROM public.%1$I c
                            WHERE c.%2$I IS NOT NULL
                              AND NOT EXISTS (SELECT 1 FROM public.%3$I p
                                              WHERE p.%4$I = c.%2$I)',
                           child, ccol, parent, pkey) INTO orphans;

            IF orphans = 0 THEN
                BEGIN
                    EXECUTE format('ALTER TABLE public.%I VALIDATE CONSTRAINT %I', child, plain_name);
                    RAISE NOTICE 'V2026100805: VALIDATE OK plain FK % on % [0 orphans]', plain_name, child;
                EXCEPTION WHEN OTHERS THEN
                    RAISE WARNING 'V2026100805: VALIDATE SKIP plain FK % on %: %', plain_name, child, SQLERRM;
                END;

                IF has_child_tenant AND has_parent_tenant THEN
                    BEGIN
                        EXECUTE format('ALTER TABLE public.%I VALIDATE CONSTRAINT %I', child, tenant_name);
                        RAISE NOTICE 'V2026100805: VALIDATE OK tenant-FK % on %', tenant_name, child;
                    EXCEPTION WHEN OTHERS THEN
                        RAISE WARNING 'V2026100805: VALIDATE SKIP tenant-FK % on %: %', tenant_name, child, SQLERRM;
                    END;
                END IF;
            ELSE
                RAISE WARNING 'V2026100805: VALIDATE SKIP %: % orphan rows in %.% → %.%. Kept NOT VALID; new writes still enforced.',
                    child, orphans, child, ccol, parent, pkey;
            END IF;
        EXCEPTION WHEN OTHERS THEN
            RAISE WARNING 'V2026100805: ORPHAN probe failed on %.% → %.%: %',
                child, ccol, parent, pkey, SQLERRM;
        END;

    END LOOP;
END $$;
