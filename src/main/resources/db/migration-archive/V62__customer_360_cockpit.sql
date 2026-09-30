-- V62__customer_360_cockpit.sql
--
-- Track 3 (Customer 360 Cockpit & Real-Time Telemetry): data-plane additions
-- that back the eight operated tabs on /customers/{idxno}.

-- 1. Track 2 deferral closed: company_id on customers (entity already maps it).
--    Backfill is best-effort from the billing account sharing the same username;
--    legacy rows without a matching users row stay NULL until claimed.
ALTER TABLE customers ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
CREATE INDEX IF NOT EXISTS idx_customers_company_id ON customers(company_id);

UPDATE customers c
   SET company_id = u.company_id
  FROM users u
 WHERE c.company_id IS NULL AND c.username = u.username;

-- 2. CRM notes — keyed on users.idxno (the cockpit URL id), not customers.idxno.
--    Retention: ON DELETE SET NULL keeps the audit row if the user record is
--    ever removed; the history survives customer deletion.
CREATE TABLE IF NOT EXISTS customer_notes (
    id              BIGSERIAL PRIMARY KEY,
    customer_idxno  BIGINT REFERENCES users(idxno) ON DELETE SET NULL,
    company_id      VARCHAR(50) NOT NULL,
    author_username VARCHAR(100) NOT NULL,
    note            TEXT NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_customer_notes_customer ON customer_notes(customer_idxno);
CREATE INDEX IF NOT EXISTS idx_customer_notes_company  ON customer_notes(company_id);

-- 3. 64-bit octet counters so radacct heatmaps do not wrap at 4.29 GB.
--    Ops: FreeRADIUS sql module must enable restore_octets to populate these.
ALTER TABLE radacct ADD COLUMN IF NOT EXISTS acctinputgigawords  BIGINT DEFAULT 0;
ALTER TABLE radacct ADD COLUMN IF NOT EXISTS acctoutputgigawords BIGINT DEFAULT 0;

-- 4. Heatmap support: the analytics queries filter radacct by username + start
--    time. Deliberately NOT a migration DDL: a plain CREATE INDEX on the hot
--    radacct table takes ACCESS EXCLUSIVE and stalls live FreeRADIUS inserts
--    for the whole build, and CREATE INDEX CONCURRENTLY cannot run inside the
--    Flyway transaction (nor on the H2 test schema). Create out-of-band during
--    a low-peak window when radacct has grown:
--      CREATE INDEX CONCURRENTLY idx_radacct_username_dates
--        ON radacct (username, acctstarttime, acctstoptime);
--    Until then the per-username cockpit scans remain acceptable at ISP scale.

-- 5. SMS history table (no outbox exists today; write-through lands in SmsScheduler.send).
--    Retention mirrors customer_notes: SET NULL keeps the audit row on user removal.
CREATE TABLE IF NOT EXISTS sms_messages (
    id              BIGSERIAL PRIMARY KEY,
    customer_idxno  BIGINT REFERENCES users(idxno) ON DELETE SET NULL,
    phone_number    VARCHAR(20),
    direction       VARCHAR(10) NOT NULL DEFAULT 'OUTBOUND',
    template_code   VARCHAR(60),
    content         TEXT,
    status          VARCHAR(20) NOT NULL DEFAULT 'SENT',
    sent_at         TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    company_id      VARCHAR(50)
);
CREATE INDEX IF NOT EXISTS idx_sms_messages_customer ON sms_messages(customer_idxno);
CREATE INDEX IF NOT EXISTS idx_sms_messages_company  ON sms_messages(company_id);