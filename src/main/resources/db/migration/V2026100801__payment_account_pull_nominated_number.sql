-- The organisation's nominated Safaricom number for a paybill / till. Safaricom's Pull
-- registration ("Pull API - Register URL") refuses a shortcode without it, so it is kept
-- with the account: registration can then run when the account is added, and be repeated
-- later to confirm it. Not a secret (it is the organisation's own line), so not encrypted.
-- Safe to run more than once.
ALTER TABLE payment_accounts ADD COLUMN IF NOT EXISTS pull_nominated_number VARCHAR(20);
