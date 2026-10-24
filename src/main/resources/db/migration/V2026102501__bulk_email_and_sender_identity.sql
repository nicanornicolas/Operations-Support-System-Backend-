-- =============================================================================
-- Bulk email, and the sender identity each company sends under.
--
-- 1. Sender identity, per company (tenant_settings). All messages go through NotifyHub; when
--    these are empty NotifyHub uses the sender set up for the business there. When set, IBS
--    asks NotifyHub to send as:
--      sms_sender_id       the SMS sender name (e.g. an Africa's Talking alphanumeric sender
--                          ID, at most 11 characters, once it is approved)
--      email_from_name     the name shown on emails ("Bedak Internet")
--      email_from_address  the address emails come from (must be allowed in NotifyHub)
--      email_reply_to      where customers' replies go
--    Changing them needs no deploy: Communications > Sender settings.
-- 2. Bulk email: email_campaigns (one per send) and email_campaign_recipients (one row per
--    person, with its own delivery state). A dispatcher sends queued rows through NotifyHub.
-- Additive and idempotent.
-- =============================================================================

ALTER TABLE tenant_settings
    ADD COLUMN IF NOT EXISTS sms_sender_id      varchar(11),
    ADD COLUMN IF NOT EXISTS email_from_name    varchar(80),
    ADD COLUMN IF NOT EXISTS email_from_address varchar(160),
    ADD COLUMN IF NOT EXISTS email_reply_to     varchar(160);

CREATE TABLE IF NOT EXISTS email_campaigns (
    id          bigserial PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES companies(id),
    template_id varchar(60),
    subject     varchar(200) NOT NULL,
    body        text         NOT NULL,
    category    varchar(20)  NOT NULL DEFAULT 'TRANSACTIONAL'
                CHECK (category IN ('TRANSACTIONAL', 'MARKETING')),
    recipients  integer      NOT NULL DEFAULT 0,
    created_by  varchar(100),
    created_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_email_campaigns_tenant_id UNIQUE (tenant_id, id)
);

CREATE TABLE IF NOT EXISTS email_campaign_recipients (
    id                  bigserial PRIMARY KEY,
    tenant_id           uuid         NOT NULL,
    campaign_id         bigint       NOT NULL,
    recipient_type      varchar(20)  NOT NULL CHECK (recipient_type IN ('CUSTOMER', 'SYSTEM_USER')),
    recipient_id        bigint       NOT NULL,
    email               varchar(160),
    name                varchar(160),
    subject             varchar(200) NOT NULL,
    body                text         NOT NULL,
    status              varchar(20)  NOT NULL DEFAULT 'QUEUED'
                        CHECK (status IN ('QUEUED', 'SENT', 'FAILED', 'SKIPPED')),
    attempts            integer      NOT NULL DEFAULT 0,
    next_attempt_at     timestamptz  NOT NULL DEFAULT now(),
    provider_message_id varchar(100),
    last_error          varchar(300),
    processed_at        timestamptz,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_email_recipients_campaign_tenant
        FOREIGN KEY (tenant_id, campaign_id) REFERENCES email_campaigns (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_email_recipients_tenant FOREIGN KEY (tenant_id) REFERENCES companies(id)
);

CREATE INDEX IF NOT EXISTS idx_email_recipients_due
    ON email_campaign_recipients (tenant_id, next_attempt_at) WHERE status = 'QUEUED';
CREATE INDEX IF NOT EXISTS idx_email_recipients_campaign ON email_campaign_recipients (campaign_id);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON email_campaigns, email_campaign_recipients TO ibs_app;
        GRANT USAGE, SELECT ON SEQUENCE email_campaigns_id_seq, email_campaign_recipients_id_seq TO ibs_app;
    END IF;
END $$;

-- a company sees and sends only its own campaigns
CALL app.secure_tenant_table('email_campaigns');
CALL app.secure_tenant_table('email_campaign_recipients');
