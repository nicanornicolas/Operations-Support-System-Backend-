-- R-06: tenant columns for the remaining high-risk scoped tables.
-- Most of these tables are not present in this deployment's baseline; every
-- ALTER is guarded with an existence check so the migration is a no-op wherever
-- the table is absent (and ADD COLUMN IF NOT EXISTS keeps it idempotent).

DO $$
BEGIN
    IF to_regclass('public.hotspot_billings') IS NOT NULL THEN
        EXECUTE 'ALTER TABLE public.hotspot_billings ADD COLUMN IF NOT EXISTS company_id VARCHAR(50)';
        EXECUTE 'ALTER TABLE public.hotspot_billings ADD COLUMN IF NOT EXISTS station_id VARCHAR(50)';
    END IF;

    IF to_regclass('public.billing_invoices') IS NOT NULL THEN
        EXECUTE 'ALTER TABLE public.billing_invoices ADD COLUMN IF NOT EXISTS company_id VARCHAR(50)';
        EXECUTE 'ALTER TABLE public.billing_invoices ADD COLUMN IF NOT EXISTS station_id VARCHAR(50)';
    END IF;

    IF to_regclass('public.radius_payment_events') IS NOT NULL THEN
        EXECUTE 'ALTER TABLE public.radius_payment_events ADD COLUMN IF NOT EXISTS company_id VARCHAR(50)';
        EXECUTE 'ALTER TABLE public.radius_payment_events ADD COLUMN IF NOT EXISTS station_id VARCHAR(50)';
    END IF;

    IF to_regclass('public.audit_log') IS NOT NULL THEN
        EXECUTE 'ALTER TABLE public.audit_log ADD COLUMN IF NOT EXISTS company_id VARCHAR(50)';
        EXECUTE 'ALTER TABLE public.audit_log ADD COLUMN IF NOT EXISTS station_id VARCHAR(50)';
    END IF;
END $$;