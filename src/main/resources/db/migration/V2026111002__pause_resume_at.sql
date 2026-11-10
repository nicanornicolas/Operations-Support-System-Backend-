-- Pauses that name their end (owner, 2026-11-10): staff choose the date and time a paused hotspot
-- session, TV or PPPoE subscription resumes, and it is resumed by itself then, with the time it
-- had left (ScheduledResumeJob, every minute). NULL: a person resumes it, as before.
-- Additive.

ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS resume_at TIMESTAMPTZ;
ALTER TABLE service_entitlements ADD COLUMN IF NOT EXISTS resume_at TIMESTAMPTZ;
ALTER TABLE pppoe_subscriptions ADD COLUMN IF NOT EXISTS resume_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS idx_hotspot_session_resume_at ON hotspot_session (resume_at) WHERE resume_at IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_service_entitlements_resume_at ON service_entitlements (resume_at) WHERE resume_at IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_pppoe_subscriptions_resume_at ON pppoe_subscriptions (resume_at) WHERE resume_at IS NOT NULL;
