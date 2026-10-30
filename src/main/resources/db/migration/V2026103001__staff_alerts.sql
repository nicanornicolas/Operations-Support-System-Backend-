-- =============================================================================
-- Alerts to the people who run the system (company admins, support and finance staff,
-- investors, platform admins), and each person's own choice of which ones they get.
--
-- 1. staff_alerts: one row per thing that happened (router down, ticket assigned, nightly
--    batch failed, ...), filed under the company it concerns. Alerts about the platform
--    itself are filed under the platform's own row (entity_type PLATFORM_ENTITY).
--    event_key makes raising the same alert twice harmless.
-- 2. staff_alert_emails: one row per person emailed, with its own delivery state. A
--    dispatcher sends queued rows through NotifyHub. Text messages go through the ordinary
--    SMS queue (sms_messages, template STAFF_<type>).
-- 3. staff_alert_preferences: a person's switches, one row per alert they changed. No row
--    means the default for their role. Personal, not company data: keyed by the account
--    (USER = users.idxno, PLATFORM_ADMIN = apiuser.idxno) and read only for the signed-in
--    account itself.
-- Additive and idempotent.
-- =============================================================================

CREATE TABLE IF NOT EXISTS staff_alerts (
    id          bigserial PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES companies(id),
    alert_type  varchar(40)  NOT NULL,
    event_key   varchar(200) NOT NULL,
    subject     varchar(200) NOT NULL,
    body        text         NOT NULL,
    emails      integer      NOT NULL DEFAULT 0,
    texts       integer      NOT NULL DEFAULT 0,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_staff_alerts_event UNIQUE (tenant_id, event_key),
    CONSTRAINT uq_staff_alerts_tenant_id UNIQUE (tenant_id, id)
);

CREATE INDEX IF NOT EXISTS idx_staff_alerts_type_created ON staff_alerts (tenant_id, alert_type, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_staff_alerts_created ON staff_alerts (created_at);

CREATE TABLE IF NOT EXISTS staff_alert_emails (
    id                  bigserial PRIMARY KEY,
    tenant_id           uuid         NOT NULL,
    alert_id            bigint       NOT NULL,
    account_type        varchar(20)  NOT NULL CHECK (account_type IN ('USER', 'PLATFORM_ADMIN', 'INVESTOR')),
    account_id          varchar(60)  NOT NULL,
    email               varchar(160) NOT NULL,
    name                varchar(160),
    status              varchar(20)  NOT NULL DEFAULT 'QUEUED'
                        CHECK (status IN ('QUEUED', 'SENT', 'FAILED')),
    attempts            integer      NOT NULL DEFAULT 0,
    next_attempt_at     timestamptz  NOT NULL DEFAULT now(),
    provider_message_id varchar(100),
    last_error          varchar(300),
    processed_at        timestamptz,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_staff_alert_emails_alert
        FOREIGN KEY (tenant_id, alert_id) REFERENCES staff_alerts (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_staff_alert_emails_tenant FOREIGN KEY (tenant_id) REFERENCES companies(id),
    CONSTRAINT uq_staff_alert_emails_once UNIQUE (alert_id, email)
);

CREATE INDEX IF NOT EXISTS idx_staff_alert_emails_due
    ON staff_alert_emails (tenant_id, next_attempt_at) WHERE status = 'QUEUED';

CREATE TABLE IF NOT EXISTS staff_alert_preferences (
    account_type  varchar(20) NOT NULL CHECK (account_type IN ('USER', 'PLATFORM_ADMIN')),
    account_id    bigint      NOT NULL,
    alert_type    varchar(40) NOT NULL,
    email_enabled boolean     NOT NULL,
    sms_enabled   boolean     NOT NULL,
    updated_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (account_type, account_id, alert_type)
);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON staff_alerts, staff_alert_emails, staff_alert_preferences TO ibs_app;
        GRANT USAGE, SELECT ON SEQUENCE staff_alerts_id_seq, staff_alert_emails_id_seq TO ibs_app;
    END IF;
END $$;

-- a company sees only the alerts about itself; platform alerts sit under the platform's row
CALL app.secure_tenant_table('staff_alerts');
CALL app.secure_tenant_table('staff_alert_emails');
