-- End of day (EOD): daily summary tables, session history and the run log.
-- See docs/eod/END_OF_DAY_BATCH.md. Nothing here changes billing or any running session.
--
-- eod_runs              one row per business date and step: status, rows, timings, error.
-- eod_job_lease         one row: which application instance is running the batch, until when
--                       (two instances never run it at the same time).
-- eod_payments_daily    per company, router, source (HOTSPOT / TV / PPPOE) and day:
--                       prompts sent, payments received, amount received.
-- eod_sessions_daily    per company, router and day (the day a session STARTED): sessions,
--                       still-open sessions, users, devices, seconds online, bytes up/down.
-- eod_router_daily      per router and day: readings, % reachable, CPU and latency.
-- eod_ledger_daily      per company, ledger account, router and day: debits and credits.
-- eod_ledger_balances   per company, ledger account and day with movement: opening, debits,
--                       credits, closing (debit positive). The trial balance as at a date is
--                       the latest row of each account on or before that date.
-- radacct_hist          RADIUS sessions that ENDED long ago, moved out of radacct so the live
--                       table (read on every sign-in) stays small. Open sessions never move.
-- radacct_all           radacct and radacct_hist together, for reports that need old sessions.
--
-- Additive and idempotent. Removing it: DROP the tables and the view; radacct is untouched
-- except for rows the batch moved, which scripts/eod/eod-undo-archive.sql puts back.

-- 1 The run log and the lease ---------------------------------------------------------------

CREATE TABLE IF NOT EXISTS eod_runs (
    business_date  date         NOT NULL,
    step           varchar(40)  NOT NULL,
    status         varchar(10)  NOT NULL,          -- RUNNING, DONE, FAILED
    rows_affected  bigint       NOT NULL DEFAULT 0,
    started_at     timestamptz  NOT NULL DEFAULT now(),
    finished_at    timestamptz,
    attempts       integer      NOT NULL DEFAULT 1,
    error          varchar(1000),
    run_by         varchar(100),
    PRIMARY KEY (business_date, step)
);

CREATE TABLE IF NOT EXISTS eod_job_lease (
    name         varchar(40)  PRIMARY KEY,
    holder       varchar(200),
    lease_until  timestamptz  NOT NULL DEFAULT '-infinity'
);
INSERT INTO eod_job_lease (name) VALUES ('eod') ON CONFLICT (name) DO NOTHING;

-- 2 Daily summaries (one company per row, under row security) -------------------------------

CREATE TABLE IF NOT EXISTS eod_payments_daily (
    tenant_id      uuid           NOT NULL REFERENCES companies(id),
    company_id     varchar(50)    NOT NULL,
    business_date  date           NOT NULL,
    router_id      bigint         NOT NULL DEFAULT 0,   -- network_device.id; 0 = not known
    source         varchar(10)    NOT NULL,             -- HOTSPOT, TV, PPPOE
    prompts        integer        NOT NULL,             -- payment requests of any outcome
    paid_count     integer        NOT NULL,
    paid_amount    numeric(19,2)  NOT NULL,
    built_at       timestamptz    NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, business_date, router_id, source)
);

CREATE TABLE IF NOT EXISTS eod_sessions_daily (
    tenant_id      uuid           NOT NULL REFERENCES companies(id),
    company_id     varchar(50)    NOT NULL,
    business_date  date           NOT NULL,             -- the day the sessions started
    router_id      bigint         NOT NULL DEFAULT 0,   -- network_device.id; 0 = not known
    sessions       integer        NOT NULL,
    open_sessions  integer        NOT NULL,             -- still running when this row was built
    users          integer        NOT NULL,             -- distinct RADIUS usernames
    devices        integer        NOT NULL,             -- distinct device MACs
    seconds        bigint         NOT NULL,
    bytes_up       bigint         NOT NULL,
    bytes_down     bigint         NOT NULL,
    built_at       timestamptz    NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, business_date, router_id)
);

CREATE TABLE IF NOT EXISTS eod_router_daily (
    tenant_id           uuid          NOT NULL REFERENCES companies(id),
    company_id          varchar(50)   NOT NULL,
    business_date       date          NOT NULL,
    router_id           bigint        NOT NULL,          -- network_routers.idxno
    readings            integer       NOT NULL,
    reachable_readings  integer       NOT NULL,
    uptime_pct          numeric(5,2)  NOT NULL,
    avg_cpu             numeric(5,1),
    max_cpu             integer,
    avg_latency_ms      numeric(9,1),
    max_latency_ms      integer,
    built_at            timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, business_date, router_id)
);

CREATE TABLE IF NOT EXISTS eod_ledger_daily (
    tenant_id      uuid           NOT NULL REFERENCES companies(id),
    company_id     varchar(50)    NOT NULL,
    business_date  date           NOT NULL,
    account_code   varchar(40)    NOT NULL,
    router_id      bigint         NOT NULL DEFAULT 0,
    postings       integer        NOT NULL,
    debit          numeric(19,2)  NOT NULL,             -- sum of positive postings
    credit         numeric(19,2)  NOT NULL,             -- sum of negative postings, as a positive number
    built_at       timestamptz    NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, business_date, account_code, router_id)
);

CREATE TABLE IF NOT EXISTS eod_ledger_balances (
    tenant_id      uuid           NOT NULL REFERENCES companies(id),
    company_id     varchar(50)    NOT NULL,
    account_code   varchar(40)    NOT NULL,
    business_date  date           NOT NULL,
    opening        numeric(19,2)  NOT NULL,
    debit          numeric(19,2)  NOT NULL,
    credit         numeric(19,2)  NOT NULL,
    closing        numeric(19,2)  NOT NULL,             -- debit positive, credit negative
    built_at       timestamptz    NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, account_code, business_date)
);
CREATE INDEX IF NOT EXISTS idx_eod_ledger_balances_date ON eod_ledger_balances (tenant_id, business_date);

-- 3 Session history ---------------------------------------------------------------------------
-- Same columns as radacct, in the same order, plus moved_at. When a column is added to radacct,
-- add it to radacct_hist too (same position) and recreate radacct_all.

CREATE TABLE IF NOT EXISTS radacct_hist (LIKE radacct);
ALTER TABLE radacct_hist ADD COLUMN IF NOT EXISTS moved_at timestamptz NOT NULL DEFAULT now();
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'radacct_hist'::regclass AND contype = 'p') THEN
        ALTER TABLE radacct_hist ADD PRIMARY KEY (radacctid);
    END IF;
END $$;
CREATE INDEX IF NOT EXISTS idx_radacct_hist_start    ON radacct_hist (acctstarttime);
CREATE INDEX IF NOT EXISTS idx_radacct_hist_stop     ON radacct_hist (acctstoptime);
CREATE INDEX IF NOT EXISTS idx_radacct_hist_tenant   ON radacct_hist (tenant_id);
CREATE INDEX IF NOT EXISTS idx_radacct_hist_username ON radacct_hist (username);
CREATE INDEX IF NOT EXISTS idx_radacct_hist_mac      ON radacct_hist (callingstationid);

-- The batch finds the rows to move by end time through radacct's existing
-- radacct_acctstoptime index; no index is added to radacct, so this migration never
-- holds a lock on the table FreeRADIUS writes to.

CREATE OR REPLACE VIEW radacct_all WITH (security_invoker = true) AS
    SELECT r.*, CAST(NULL AS timestamptz) AS moved_at FROM radacct r
    UNION ALL
    SELECT h.* FROM radacct_hist h;

-- 4 Rights and row security -------------------------------------------------------------------

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON eod_runs, eod_job_lease TO ibs_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON eod_payments_daily, eod_sessions_daily, eod_router_daily,
              eod_ledger_daily, eod_ledger_balances TO ibs_app;
        GRANT SELECT, INSERT, DELETE ON radacct_hist TO ibs_app;
        GRANT SELECT ON radacct_all TO ibs_app;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
        GRANT SELECT ON eod_runs, eod_payments_daily, eod_sessions_daily, eod_router_daily,
              eod_ledger_daily, eod_ledger_balances, radacct_hist, radacct_all TO ibs_readonly_platform;
    END IF;
END $$;

CALL app.secure_tenant_table('eod_payments_daily');
CALL app.secure_tenant_table('eod_sessions_daily');
CALL app.secure_tenant_table('eod_router_daily');
CALL app.secure_tenant_table('eod_ledger_daily');
CALL app.secure_tenant_table('eod_ledger_balances');
-- like radacct: a session row may have no company (an unknown router); such rows are platform-only
CALL app.secure_optional_tenant_table('radacct_hist');
