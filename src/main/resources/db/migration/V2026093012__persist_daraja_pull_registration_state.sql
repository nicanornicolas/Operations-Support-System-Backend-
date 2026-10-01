-- ============================================================================
-- Persist Daraja Pull registration state on payment_accounts.
--
-- Without this, registration has to run on every boot. Safaricom rejects a second
-- register call for an already-registered shortcode, so boot-time registration would
-- turn a healthy account into a permanently FAILED one after the first success.
--
-- State is per payment account, not per company: a company can hold both a PAYBILL and
-- a TILL, and Pull registers a shortcode.
--
-- NULL status means "never attempted", which is deliberately distinct from FAILED:
-- an unattempted account is a fresh tenant, a FAILED one needs an operator to retry.
-- The startup validator warns on either and never throws -- an unregistered shortcode
-- degrades reconciliation, it does not break the tenant.
-- ============================================================================

ALTER TABLE payment_accounts
    ADD COLUMN IF NOT EXISTS pull_registration_status  varchar(20),
    ADD COLUMN IF NOT EXISTS pull_registered_at        timestamp,
    ADD COLUMN IF NOT EXISTS pull_registration_error   text,
    ADD COLUMN IF NOT EXISTS pull_registered_by        varchar(64);

COMMENT ON COLUMN payment_accounts.pull_registration_status IS
    'NULL = never attempted; REGISTERED / ALREADY_REGISTERED / FAILED';
COMMENT ON COLUMN payment_accounts.pull_registered_by IS
    'SYSTEM on the create/seeder path, or the admin username on the manual retry endpoint.';

-- The startup validator's "which accounts still need attention" probe.
CREATE INDEX IF NOT EXISTS idx_payment_accounts_pull_status
    ON payment_accounts (pull_registration_status)
    WHERE pull_registration_status IS DISTINCT FROM 'REGISTERED';
