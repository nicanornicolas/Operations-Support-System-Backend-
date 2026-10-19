-- Customer care may pause a TV's access the way a hotspot session is paused: the entitlement
-- goes to SUSPENDED (the expiry sweep only ends ACTIVE ones) and keeps the time it had left.
ALTER TABLE public.service_entitlements
    ADD COLUMN IF NOT EXISTS paused_at timestamptz,
    ADD COLUMN IF NOT EXISTS paused_remaining_seconds bigint,
    ADD COLUMN IF NOT EXISTS pause_count integer NOT NULL DEFAULT 0;
