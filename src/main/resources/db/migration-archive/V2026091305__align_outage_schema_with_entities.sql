-- R-07: align V33 outage tables with the JPA entities (entities are the
-- source of truth). V33 created:
--   network_outages           router_id BIGINT NOT NULL, station_id BIGINT,
--                             ended_at, status DEFAULT 'ACTIVE'
--   session_accounting_policies company_id UUID, is_default ...
--   service_credits           customer_id BIGINT, company_id UUID,
--                             amount, bonus_time_minutes, reason ...
-- while the entities expect company_id/station_id VARCHAR(50) codes,
-- customer_id UUID, policy/resolved_at/reason, credit_amount/credit_reason,
-- applied/is_active etc. Every statement is guarded for idempotency.

DO $$
BEGIN
    ------------------------------------------------------------------------
    -- network_outages
    ------------------------------------------------------------------------
    IF to_regclass('public.network_outages') IS NOT NULL THEN

        -- station_id: entity is String (VARCHAR(50)); V33 verb used BIGINT.
        IF EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema='public' AND table_name='network_outages'
                     AND column_name='station_id' AND data_type='bigint') THEN
            ALTER TABLE public.network_outages
                ALTER COLUMN station_id TYPE VARCHAR(50) USING station_id::text;
        END IF;
        EXECUTE 'ALTER TABLE public.network_outages ADD COLUMN IF NOT EXISTS company_id VARCHAR(50)';
        EXECUTE 'ALTER TABLE public.network_outages ADD COLUMN IF NOT EXISTS policy VARCHAR(30)';
        EXECUTE 'ALTER TABLE public.network_outages ADD COLUMN IF NOT EXISTS reason VARCHAR(500)';
        EXECUTE 'ALTER TABLE public.network_outages ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP';

        -- Entity uses resolved_at, V33 created ended_at.
        IF EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema='public' AND table_name='network_outages'
                     AND column_name='ended_at') THEN
            ALTER TABLE public.network_outages RENAME COLUMN ended_at TO resolved_at;
        END IF;
        EXECUTE 'ALTER TABLE public.network_outages ADD COLUMN IF NOT EXISTS resolved_at TIMESTAMP';

-- Entity has no router_id (V33 wrote router_id BIGINT NOT NULL). Preserve any
-- history by renaming the column instead of dropping it, keeping it available
-- for backfills/reporting.
IF EXISTS (SELECT 1 FROM information_schema.columns
           WHERE table_schema='public' AND table_name='network_outages'
             AND column_name='router_id') THEN
    ALTER TABLE public.network_outages RENAME COLUMN router_id TO router_idxno;
END IF;

        -- status: entity enum is SCHEDULED…CANCELLED; V33 default was 'ACTIVE'.
        EXECUTE 'ALTER TABLE public.network_outages ALTER COLUMN status SET DEFAULT ''SCHEDULED''';
    END IF;

    ------------------------------------------------------------------------
    -- session_accounting_policies
    ------------------------------------------------------------------------
    IF to_regclass('public.session_accounting_policies') IS NOT NULL THEN
        IF EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema='public' AND table_name='session_accounting_policies'
                     AND column_name='company_id' AND data_type='uuid') THEN
            ALTER TABLE public.session_accounting_policies
                ALTER COLUMN company_id TYPE VARCHAR(50) USING company_id::text;
        END IF;
        EXECUTE 'ALTER TABLE public.session_accounting_policies ADD COLUMN IF NOT EXISTS station_id VARCHAR(50)';
        EXECUTE 'ALTER TABLE public.session_accounting_policies ADD COLUMN IF NOT EXISTS credit_percentage INTEGER';
        EXECUTE 'ALTER TABLE public.session_accounting_policies ADD COLUMN IF NOT EXISTS minimum_outage_minutes INTEGER';
        EXECUTE 'ALTER TABLE public.session_accounting_policies ADD COLUMN IF NOT EXISTS is_active BOOLEAN DEFAULT TRUE';
        EXECUTE 'ALTER TABLE public.session_accounting_policies ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP';

        -- Entity keys on (company_id, station_id) now; the V33 unique index on
        -- company_id alone would block station-scoped policies.
        EXECUTE 'DROP INDEX IF EXISTS uq_company_outage_policy';
        EXECUTE 'CREATE UNIQUE INDEX IF NOT EXISTS uq_company_station_outage_policy '
            || 'ON public.session_accounting_policies(company_id, COALESCE(station_id, ''__ALL__''))';
    END IF;

    ------------------------------------------------------------------------
    -- service_credits
    ------------------------------------------------------------------------
    IF to_regclass('public.service_credits') IS NOT NULL THEN
        IF EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema='public' AND table_name='service_credits'
                     AND column_name='customer_id' AND data_type='bigint') THEN
            ALTER TABLE public.service_credits RENAME COLUMN customer_id TO customer_idxno;
            EXECUTE 'ALTER TABLE public.service_credits ADD COLUMN IF NOT EXISTS customer_id UUID';
        END IF;
        EXECUTE 'ALTER TABLE public.service_credits ADD COLUMN IF NOT EXISTS customer_id UUID';
        IF EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema='public' AND table_name='service_credits'
                     AND column_name='company_id' AND data_type='uuid') THEN
            ALTER TABLE public.service_credits
                ALTER COLUMN company_id TYPE VARCHAR(50) USING company_id::text;
        END IF;
        EXECUTE 'ALTER TABLE public.service_credits ADD COLUMN IF NOT EXISTS station_id VARCHAR(50)';
        EXECUTE 'ALTER TABLE public.service_credits ADD COLUMN IF NOT EXISTS applied BOOLEAN DEFAULT FALSE';
        EXECUTE 'ALTER TABLE public.service_credits ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP';

        IF EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema='public' AND table_name='service_credits'
                     AND column_name='amount') THEN
            ALTER TABLE public.service_credits RENAME COLUMN amount TO credit_amount;
        END IF;
        IF EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema='public' AND table_name='service_credits'
                     AND column_name='reason') THEN
            ALTER TABLE public.service_credits RENAME COLUMN reason TO credit_reason;
        END IF;
        EXECUTE 'ALTER TABLE public.service_credits DROP COLUMN IF EXISTS bonus_time_minutes';
    END IF;
END $$;