-- Promotional SMS (BE-27), owner decisions of 18 Oct:
--   * every PPPoE customer and every phone that ever bought hotspot access may receive promotions;
--   * every promotion ends with a call/WhatsApp number to opt out; staff record the opt-out and the
--     number is never sent a promotion again;
--   * sent through the same queue and provider route (NotifyHub) as every other SMS, inside the same
--     daily limit per company, with operational SMS always first; promotions only 08:00-19:00 EAT;
--   * company admins (01) and system administrators send; managers (02) may draft.
--
-- sms_campaigns  one promotion: its text, who drafted and who sent it. Progress is read from the
--                queue (sms_messages.campaign_id).
-- sms_optouts    phone numbers (2547XXXXXXXX) that asked not to receive promotions, per company.
-- sms_messages   gains priority (0 = operational, 1 = promotion; lower goes first) and campaign_id.
--
-- Additive and idempotent.

ALTER TABLE sms_messages ADD COLUMN IF NOT EXISTS priority smallint NOT NULL DEFAULT 0;
ALTER TABLE sms_messages ADD COLUMN IF NOT EXISTS campaign_id bigint;
CREATE INDEX IF NOT EXISTS idx_sms_messages_campaign ON sms_messages (campaign_id) WHERE campaign_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS sms_campaigns (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES companies(id),
    company_id    varchar(50) NOT NULL,
    name          varchar(120) NOT NULL,
    -- the text people wrote; the opt-out line is added when it is sent
    message       text NOT NULL,
    opt_out_line  varchar(200),
    -- DRAFT, QUEUED (sent to the queue) or CANCELLED (the rest of its queue withdrawn)
    status        varchar(15) NOT NULL DEFAULT 'DRAFT',
    recipients    integer,
    created_by    varchar(100),
    created_at    timestamptz NOT NULL DEFAULT now(),
    queued_by     varchar(100),
    queued_at     timestamptz,
    cancelled_by  varchar(100),
    cancelled_at  timestamptz,
    CONSTRAINT ck_sms_campaigns_status CHECK (status IN ('DRAFT', 'QUEUED', 'CANCELLED'))
);
CREATE INDEX IF NOT EXISTS idx_sms_campaigns_tenant ON sms_campaigns (tenant_id, created_at DESC);

CREATE TABLE IF NOT EXISTS sms_optouts (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   uuid NOT NULL REFERENCES companies(id),
    company_id  varchar(50) NOT NULL,
    phone       varchar(20) NOT NULL,           -- 2547XXXXXXXX / 2541XXXXXXXX
    -- how the customer asked: CALL, WHATSAPP, IN_PERSON, OTHER
    channel     varchar(20) NOT NULL DEFAULT 'CALL',
    note        varchar(200),
    created_by  varchar(100),
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_sms_optouts_phone UNIQUE (tenant_id, phone)
);

DROP TRIGGER IF EXISTS trg_stamp_tenant ON sms_campaigns;
CREATE TRIGGER trg_stamp_tenant BEFORE INSERT ON sms_campaigns
    FOR EACH ROW EXECUTE FUNCTION app.stamp_tenant();
DROP TRIGGER IF EXISTS trg_stamp_tenant ON sms_optouts;
CREATE TRIGGER trg_stamp_tenant BEFORE INSERT ON sms_optouts
    FOR EACH ROW EXECUTE FUNCTION app.stamp_tenant();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE ON sms_campaigns TO ibs_app;
        GRANT SELECT, INSERT, DELETE ON sms_optouts TO ibs_app;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
        GRANT SELECT ON sms_campaigns, sms_optouts TO ibs_readonly_platform;
    END IF;
END $$;

CALL app.secure_tenant_table('sms_campaigns');
CALL app.secure_tenant_table('sms_optouts');
