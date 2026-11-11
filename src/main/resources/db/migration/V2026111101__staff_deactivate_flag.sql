-- Deactivate / Activate for hotspot purchases and TVs (owner, 2026-11-11), like PPPoE's
-- Deactivate: staff block a customer without losing the time left, for any package length, and
-- Activate gives the time back. It uses the pause machinery (status PAUSED / SUSPENDED, the time
-- left kept in paused_remaining_seconds) but does not count as one of the customer's pauses.
-- deactivated tells the two apart on screen and in the rules. Additive.

ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS deactivated BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE service_entitlements ADD COLUMN IF NOT EXISTS deactivated BOOLEAN NOT NULL DEFAULT FALSE;
