-- Hotspot sessions cut off by a router Stop, and the outage time they were never given back.
--
-- 1. hotspot_outage_credits: one row per session per outage it was given time back for.
--    hotspot_session.outage_credit_outage_id holds only the LAST outage, so a session that
--    lived through two outages could not show whether it was credited for the first. The
--    rows already known from that column are copied in as HISTORY.
-- 2. network_outages.missed_credit_checked_at: when the outage was checked for sessions its
--    credit missed. Until November 2026 a router Stop marked a paid session DISCONNECTED, and
--    the credit only took ACTIVE sessions; after a power cut the router's Accounting-On ended
--    every login on it seconds before the credit ran. OutageResponseService gives that time
--    back once per outage; outages credited from now on are marked as checked when credited.
-- 3. Paid sessions a router Stop ended while their time was still running are ACTIVE again:
--    still signed in to RADIUS, no data limit, and no other running or paused session on the
--    same device (the one ending last is kept). Staff disconnects and data-limit cut-offs have
--    no RADIUS login and are left alone.
-- Additive and idempotent.

CREATE TABLE IF NOT EXISTS hotspot_outage_credits (
    outage_id   uuid        NOT NULL,
    session_id  bigint      NOT NULL REFERENCES hotspot_session (id) ON DELETE CASCADE,
    tenant_id   uuid        NOT NULL REFERENCES companies (id),
    minutes     integer     NOT NULL,
    -- SETTLE: credited when the outage was settled; MISSED: given back afterwards;
    -- HISTORY: copied from hotspot_session.outage_credit_outage_id by this migration
    source      varchar(20) NOT NULL CHECK (source IN ('SETTLE', 'MISSED', 'HISTORY')),
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (outage_id, session_id),
    CONSTRAINT fk_hotspot_outage_credits_outage
        FOREIGN KEY (tenant_id, outage_id) REFERENCES network_outages (tenant_id, id)
);

CREATE INDEX IF NOT EXISTS idx_hotspot_outage_credits_session ON hotspot_outage_credits (session_id);

ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS missed_credit_checked_at timestamptz;

INSERT INTO hotspot_outage_credits (outage_id, session_id, tenant_id, minutes, source)
SELECT s.outage_credit_outage_id, s.id, s.tenant_id, COALESCE(s.outage_credit_minutes, 0), 'HISTORY'
FROM hotspot_session s
JOIN network_outages o ON o.id = s.outage_credit_outage_id AND o.tenant_id = s.tenant_id
WHERE s.outage_credit_outage_id IS NOT NULL
ON CONFLICT DO NOTHING;

UPDATE hotspot_session SET session_status = 'ACTIVE', ended_at = NULL
WHERE id IN (
    SELECT DISTINCT ON (s.mac_address) s.id
    FROM hotspot_session s
    WHERE s.session_status = 'DISCONNECTED'
      AND s.expires_at > (now() AT TIME ZONE 'Africa/Nairobi')
      AND EXISTS (SELECT 1 FROM radcheck r WHERE r.username = s.voucher_code)
      AND NOT EXISTS (SELECT 1 FROM radcheck r WHERE r.username = s.voucher_code AND r.attribute = 'Max-Octets')
      AND NOT EXISTS (SELECT 1 FROM hotspot_session a
                      WHERE a.mac_address = s.mac_address
                        AND (a.session_status = 'PAUSED'
                             OR (a.session_status = 'ACTIVE' AND a.expires_at > (now() AT TIME ZONE 'Africa/Nairobi'))))
    ORDER BY s.mac_address, s.expires_at DESC
);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON hotspot_outage_credits TO ibs_app;
    END IF;
END $$;

-- a company sees only the credits of its own sessions
CALL app.secure_tenant_table('hotspot_outage_credits');
