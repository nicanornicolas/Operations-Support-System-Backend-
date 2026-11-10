-- Hotspot purchases: usage across sign-ins, and validity from the first sign-in.
--
-- 1. Usage. data_uploaded_bytes / data_downloaded_bytes were overwritten with the counters of
--    each RADIUS sign-in, so after a phone reconnected only its last sign-in's usage was kept.
--    The counters of sign-ins that ended are now kept in usage_closed_*; the data_* totals are
--    those plus the current sign-in's counters. usage_acct_session_id is the current sign-in.
-- 2. Validity from the first sign-in (owner, 2026-11-10). A purchase waits for its first
--    sign-in at most the package length, and never more than 3 hours; its time starts then.
--    While awaits_first_sign_in is true, expires_at is that last moment.
-- Additive: new columns with defaults; existing purchases keep their times.

ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS usage_closed_up_bytes BIGINT NOT NULL DEFAULT 0;
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS usage_closed_down_bytes BIGINT NOT NULL DEFAULT 0;
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS usage_acct_session_id VARCHAR(64);
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS awaits_first_sign_in BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS first_sign_in_at TIMESTAMP;

CREATE INDEX IF NOT EXISTS idx_hotspot_session_awaits_first_sign_in
    ON hotspot_session (id) WHERE awaits_first_sign_in;
