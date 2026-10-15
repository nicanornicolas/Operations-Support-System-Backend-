-- =============================================================================
-- A paybill or till shared by several companies (owner decision 2026-10-14).
-- Additive and safe to run more than once.
--
-- Until now an active short code belonged to one company (V2026100501). Some separate
-- companies really do collect through one paybill (the Beesmart companies), so a short code
-- may now be active under several companies, on two conditions:
--   * every active account with that short code is marked shared, so no paybill becomes
--     shared by accident: one company's own paybill stays its own unless it is marked; and
--   * they are all the same kind of account (paybill or till).
-- A company still has at most one active account per short code.
--
-- Customer prompts are unaffected: each answer is traced by its own checkout id. Safaricom's
-- statement of a shared paybill lists every sharing company's payments; reconciliation sorts
-- them by receipt (DarajaReconciliationService).
--
-- The rule needs to see every company's accounts, which row security hides from the
-- application, so it runs with the rights of the migration's role (as the RADIUS helpers do).
-- =============================================================================

ALTER TABLE payment_accounts ADD COLUMN IF NOT EXISTS shared boolean NOT NULL DEFAULT false;

COMMENT ON COLUMN payment_accounts.shared IS
    'The short code is deliberately shared with other companies; every active account with it must say so.';

CREATE UNIQUE INDEX IF NOT EXISTS uq_payment_accounts_active_short_code_company
    ON payment_accounts (provider, short_code, company_id)
    WHERE is_active;

DROP INDEX IF EXISTS uq_payment_accounts_active_short_code;

CREATE OR REPLACE FUNCTION app.payment_account_short_code_rule() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, app, pg_temp AS $$
DECLARE
    other_company text;
    other_type    text;
    other_shared  boolean;
BEGIN
    IF NOT NEW.is_active THEN
        RETURN NULL;
    END IF;
    -- two companies adding the same short code at the same moment are taken one after the other
    PERFORM pg_advisory_xact_lock(hashtextextended('payment_accounts:' || NEW.provider || ':' || NEW.short_code, 0));

    SELECT c.code, pa.account_type, pa.shared
      INTO other_company, other_type, other_shared
      FROM payment_accounts pa
      JOIN companies c ON c.id = pa.company_id
     WHERE pa.is_active
       AND pa.provider = NEW.provider
       AND pa.short_code = NEW.short_code
       AND pa.company_id <> NEW.company_id
       AND (NOT pa.shared OR NOT NEW.shared OR pa.account_type <> NEW.account_type)
     LIMIT 1;

    IF other_company IS NOT NULL THEN
        RAISE EXCEPTION '%', format('Short code %s is already in use by company %s%s', NEW.short_code, other_company,
                CASE WHEN other_type <> NEW.account_type THEN ' as a ' || other_type
                     ELSE ' and is not marked shared on both accounts' END)
            USING ERRCODE = '23505', CONSTRAINT = 'payment_accounts_short_code_rule';
    END IF;
    RETURN NULL;
END $$;

DROP TRIGGER IF EXISTS trg_payment_accounts_short_code_rule ON payment_accounts;
CREATE TRIGGER trg_payment_accounts_short_code_rule
    AFTER INSERT OR UPDATE OF provider, short_code, company_id, is_active, shared, account_type ON payment_accounts
    FOR EACH ROW EXECUTE FUNCTION app.payment_account_short_code_rule();
