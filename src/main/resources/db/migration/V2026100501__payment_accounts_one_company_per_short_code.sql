-- =============================================================================
-- V2026100501 — Payments: an active paybill / till number belongs to one company.
--
-- A payment callback is traced to its company through the short code (blueprint D-09).
-- Two active accounts with the same provider and short code would make that ambiguous,
-- so the database now refuses the second one. The application checks the same rule first
-- and answers with a readable message; this index is the guarantee.
--
-- Self-guarding: stops with the list of duplicates instead of failing half way.
-- =============================================================================

DO $$
DECLARE
    duplicates text;
BEGIN
    SELECT string_agg(provider || ' ' || short_code || ' x' || n, ', ')
      INTO duplicates
      FROM (SELECT provider, short_code, count(*) AS n
              FROM payment_accounts
             WHERE is_active
             GROUP BY provider, short_code
            HAVING count(*) > 1) d;
    IF duplicates IS NOT NULL THEN
        RAISE EXCEPTION 'payment_accounts: active short codes used more than once (%). Deactivate the extra account(s), then deploy again.', duplicates;
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_payment_accounts_active_short_code
    ON payment_accounts (provider, short_code)
    WHERE is_active;
