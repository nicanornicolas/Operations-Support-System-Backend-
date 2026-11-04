-- =============================================================================
-- Messages a platform administrator sends to investors (owner request, 2026-11-04).
-- Additive and safe to run more than once.
--
-- One row per investor per send: what was said, on which channels, and how many emails
-- and text messages were queued. The emails go through the staff-alert email queue and the
-- texts through the SMS queue, which keep their own delivery status.
--
-- An investor belongs to the platform, not to one company, so this table has no company
-- column of its own and no row security: it is read and written only through endpoints
-- that narrow to one investor (the investor's own, or a SYSADMIN's).
-- =============================================================================

CREATE TABLE IF NOT EXISTS investor_messages (
    id            bigserial    PRIMARY KEY,
    investor_id   uuid         NOT NULL REFERENCES investors (id) ON DELETE CASCADE,
    -- the company the text messages were sent under (whose SMS account carries them)
    company_code  varchar(50),
    -- one send to several investors shares a batch
    batch_id      uuid         NOT NULL,
    send_email    boolean      NOT NULL,
    send_sms      boolean      NOT NULL,
    subject       varchar(200),
    body          text         NOT NULL,
    sms_text      varchar(480),
    emails        integer      NOT NULL DEFAULT 0,
    texts         integer      NOT NULL DEFAULT 0,
    sent_by       varchar(100) NOT NULL,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT chk_investor_messages_channel CHECK (send_email OR send_sms)
);

CREATE INDEX IF NOT EXISTS idx_investor_messages_investor ON investor_messages (investor_id, created_at DESC);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE ON investor_messages TO ibs_app;
        GRANT USAGE, SELECT ON SEQUENCE investor_messages_id_seq TO ibs_app;
    END IF;
END $$;
