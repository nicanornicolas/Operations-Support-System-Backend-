-- Keep payment account types structurally aligned with PaymentAccountType.
UPDATE payment_accounts
SET account_type = UPPER(TRIM(account_type))
WHERE account_type IS DISTINCT FROM UPPER(TRIM(account_type));

DO $$
DECLARE bad_count INTEGER;
BEGIN
    SELECT COUNT(*) INTO bad_count
    FROM payment_accounts
    WHERE account_type NOT IN ('PAYBILL', 'TILL', 'BANK');
    IF bad_count > 0 THEN
        RAISE EXCEPTION 'V35 aborted: % payment_accounts row(s) have an unsupported account_type. Fix: SELECT id, company_id, account_type FROM payment_accounts WHERE account_type NOT IN (''PAYBILL'', ''TILL'', ''BANK'');', bad_count;
    END IF;
END $$;

DO $$
DECLARE bad_count INTEGER;
BEGIN
    SELECT COUNT(*) INTO bad_count
    FROM payment_accounts
    WHERE account_type = 'PAYBILL'
      AND account_reference IS NOT NULL;
    IF bad_count > 0 THEN
        RAISE EXCEPTION 'V35 aborted: % PAYBILL row(s) have account_reference populated. Review and clear them before migration.', bad_count;
    END IF;
END $$;

DO $$
DECLARE bad_count INTEGER;
BEGIN
    SELECT COUNT(*) INTO bad_count
    FROM (
        SELECT company_id, account_type
        FROM payment_accounts
        WHERE is_default = TRUE AND is_active = TRUE
        GROUP BY company_id, account_type
        HAVING COUNT(*) > 1
    ) duplicates;
    IF bad_count > 0 THEN
        RAISE EXCEPTION 'V35 aborted: % company/type pair(s) have duplicate active default payment accounts. Resolve duplicates before migration.', bad_count;
    END IF;
END $$;

ALTER TABLE payment_accounts
    ADD CONSTRAINT chk_payment_account_type
    CHECK (account_type IN ('PAYBILL', 'TILL', 'BANK'));

ALTER TABLE payment_accounts
    ADD CONSTRAINT chk_paybill_no_till_reference
    CHECK (account_type <> 'PAYBILL' OR account_reference IS NULL);

CREATE UNIQUE INDEX IF NOT EXISTS uq_payment_accounts_default_active
    ON payment_accounts (company_id, account_type)
    WHERE is_default = TRUE AND is_active = TRUE;

COMMENT ON CONSTRAINT chk_payment_account_type ON payment_accounts IS
    'Mirrors Java PaymentAccountType; update both with a new Flyway migration.';
COMMENT ON CONSTRAINT chk_paybill_no_till_reference ON payment_accounts IS
    'account_reference is TILL-specific; PAYBILL PartyB must use short_code.';
COMMENT ON INDEX uq_payment_accounts_default_active IS
    'At most one active default payment account per company and account type.';
