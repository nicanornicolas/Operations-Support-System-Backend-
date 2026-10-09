-- Outage plan, phases 2 to 4: give time back after a power outage, tell the affected
-- customers by SMS, and let staff add time to or pause one customer's session.
--
-- Additive: new nullable columns (or with a default) on three existing tables. No new table,
-- so nothing to add to row security.

-- ---------------------------------------------------------------------------
-- network_outages: what was done about each outage
-- ---------------------------------------------------------------------------
-- credit_status: NULL          not decided yet (open, or closed and the cause is still unknown)
--                APPLIED       sessions on this router were given the lost time back
--                NOT_ELIGIBLE  the router stayed on (connection lost only), or closed by hand
--                REFUSED       an administrator refused the credit (and it was taken back if applied)
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS credit_status VARCHAR(20);
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS credited_sessions INTEGER NOT NULL DEFAULT 0;
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS credited_minutes BIGINT NOT NULL DEFAULT 0;
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS credit_decided_at TIMESTAMPTZ;
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS credit_decided_by VARCHAR(100);
-- username of the person who closed the outage by hand; NULL when the health job closed it
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS closed_by VARCHAR(100);
-- when the "we are having an outage" SMS was queued, and to how many phone numbers
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS outage_sms_at TIMESTAMPTZ;
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS outage_sms_count INTEGER NOT NULL DEFAULT 0;
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS restored_sms_at TIMESTAMPTZ;

-- Outages closed before this release are left alone: no credit is applied to them.
UPDATE network_outages SET credit_status = 'NOT_ELIGIBLE'
WHERE status = 'RESOLVED' AND credit_status IS NULL;

-- ---------------------------------------------------------------------------
-- hotspot_session: pause, and the last outage credit
-- ---------------------------------------------------------------------------
-- session_status gains the value PAUSED: the customer is disconnected, the clock is stopped,
-- and paused_remaining_seconds is given back when a person resumes the session.
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS paused_at TIMESTAMPTZ;
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS paused_remaining_seconds BIGINT;
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS pause_count INTEGER NOT NULL DEFAULT 0;
-- the last outage this session was credited for, and by how many minutes (needed to take it back)
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS outage_credit_outage_id UUID;
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS outage_credit_minutes INTEGER;

CREATE INDEX IF NOT EXISTS idx_hotspot_session_outage_credit
    ON hotspot_session (outage_credit_outage_id) WHERE outage_credit_outage_id IS NOT NULL;

-- ---------------------------------------------------------------------------
-- pppoe_subscriptions: pause
-- ---------------------------------------------------------------------------
-- A paused subscription has status SUSPENDED and paused_at set; paused_remaining_days is
-- given back from the day it is resumed.
ALTER TABLE pppoe_subscriptions ADD COLUMN IF NOT EXISTS paused_at TIMESTAMPTZ;
ALTER TABLE pppoe_subscriptions ADD COLUMN IF NOT EXISTS paused_remaining_days INTEGER;
ALTER TABLE pppoe_subscriptions ADD COLUMN IF NOT EXISTS pause_count INTEGER NOT NULL DEFAULT 0;
