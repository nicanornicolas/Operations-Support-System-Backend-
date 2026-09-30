-- BACKEND_API_CONCERNS 22.1: RadacctByteMath computes gigawords * 2^32 + octets, but
-- V2026071501 creates radacct from the stock FreeRADIUS schema, which has no gigawords
-- columns. On any database built from the migrations every consumer of that expression
-- failed with: column "acctoutputgigawords" does not exist
-- (live sessions, operations cockpit usage, customer analytics, accounting ingest,
-- MaxOctetsWatcher quota enforcement).
--
-- The local dev database already has these columns (hand-built schema), so IF NOT EXISTS
-- makes this a no-op there. DEFAULT 0 is correct for both FreeRADIUS writer styles:
--   * stock queries.conf folds gigawords into acct*octets (gigawords << 32 | octets),
--     so these stay 0 and the total is the octets value;
--   * a custom queries.conf that writes Acct-*-Gigawords separately fills them and
--     the formula reconstructs the 64-bit total.
ALTER TABLE radacct ADD COLUMN IF NOT EXISTS acctinputgigawords BIGINT NOT NULL DEFAULT 0;
ALTER TABLE radacct ADD COLUMN IF NOT EXISTS acctoutputgigawords BIGINT NOT NULL DEFAULT 0;
