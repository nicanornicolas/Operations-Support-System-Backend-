-- =============================================================================
-- SMS & Emails: messages to a part of the network.
--
-- 1. sms_campaigns gains
--      kind      PROMOTION (marketing, opt-out line, sent in the promotion window) or
--                NOTICE (an ordinary message to chosen customers, sent straight away)
--      audience  the part of the network it was sent to: regions, locations, stations,
--                MikroTiks and customer types, as chosen on the screen. NULL = whole company.
-- 2. The menu entry "Bulk Email" is called "SMS & Emails". Its key and address do not change,
--    so every role keeps the access it has.
-- Additive and idempotent.
-- =============================================================================

ALTER TABLE sms_campaigns
    ADD COLUMN IF NOT EXISTS kind     varchar(20) NOT NULL DEFAULT 'PROMOTION',
    ADD COLUMN IF NOT EXISTS audience jsonb;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_sms_campaigns_kind') THEN
        ALTER TABLE sms_campaigns ADD CONSTRAINT ck_sms_campaigns_kind CHECK (kind IN ('PROMOTION', 'NOTICE'));
    END IF;
END $$;

UPDATE menu_items SET label = 'SMS & Emails'
 WHERE menu_id = 'nav-communications_bulk-email' AND label = 'Bulk Email';
