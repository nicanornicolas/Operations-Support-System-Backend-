-- =============================================================================
-- V2026091301: Canonicalize account_postings account codes
--   Renames legacy string aliases to their canonical GAAP numeric codes so the
--   Payments Ledger (/finance/transactions?accountCode=1110), P&L, funds-flow
--   summary, and trial balance all read the same reality.
--
--   Idempotent: UPDATE ... WHERE account_code = <alias> is naturally safe to
--   re-run — after the first run no alias rows remain.
--
--   Safety: a plain alias rename cannot overwrite an existing canonical row,
--   because the unique index uq_account_postings_source
--   (source_type, source_id, account_code) rejects the collision.
-- =============================================================================

UPDATE account_postings SET account_code = '1110' WHERE account_code = 'M_PESA_RECEIVABLE';
UPDATE account_postings SET account_code = '2100' WHERE account_code = 'M_PESA_SETTLEMENT';
UPDATE account_postings SET account_code = '1130' WHERE account_code = 'PETTY_CASH';
UPDATE account_postings SET account_code = '4100' WHERE account_code = 'HOTSPOT_REVENUE';
UPDATE account_postings SET account_code = '4200' WHERE account_code = 'PPPOE_REVENUE';
UPDATE account_postings SET account_code = '4400' WHERE account_code = 'REFUND_REVENUE';
UPDATE account_postings SET account_code = '5100' WHERE account_code = 'BANDWIDTH_COST';
UPDATE account_postings SET account_code = '6100' WHERE account_code = 'OPERATING_EXPENSE';
UPDATE account_postings SET account_code = '6500' WHERE account_code = 'WRITE_OFF_EXPENSE';

-- Post-deploy verification (run manually):
--   SELECT account_code, count(*) FROM account_postings GROUP BY account_code ORDER BY account_code;
-- Expect only numeric codes and no leftover aliases.