-- Which RADIUS password each router was last given, so a router left with an old one shows up
-- before a customer is affected.
--
-- Why: the shared RADIUS password was rotated on 2026-10-11 04:10. Only the two routers that were
-- live then were updated. BEESMART C - WESTLANDS and Beesmart C Consolata, linked on 2026-10-09,
-- kept the old password: the RADIUS server refused every sign-in from them for days while their
-- pages showed "Online".
--
-- Only a fingerprint is stored (first 8 hex digits of the SHA-256 of the password, the same value
-- the ops scripts print), never the password. NULL = not known: the router was set up before this
-- release and has not been reprovisioned since.
--
-- Additive and idempotent.

ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS radius_secret_fp varchar(16);
ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS radius_secret_set_at timestamptz;
-- ZTP, REPROVISION, DIRECT_LINK or MANUAL_PUSH (a password typed in by a person)
ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS radius_secret_set_by varchar(20);
