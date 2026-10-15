-- Customer network watch: can the router sign customers in?
--
-- Why: BEESMART C - WESTLANDS (found 2026-10-14) held a RADIUS password the server did not
-- accept. For days it showed "Online" and "Healthy" while every sign-in failed: 1,060
-- requests, 1,060 timeouts. The router keeps these counters itself; nothing read them.
--
-- Each check now stores the router's own RADIUS counters (running totals since the router
-- last started). Comparing two checks shows whether requests in between were answered.
--
-- Additive and idempotent. Rows written before this migration keep NULL here.

ALTER TABLE router_lan_scans ADD COLUMN IF NOT EXISTS radius_requests bigint;
-- answered "yes"
ALTER TABLE router_lan_scans ADD COLUMN IF NOT EXISTS radius_accepts bigint;
-- answered "no" (an answer all the same: the server and the password work)
ALTER TABLE router_lan_scans ADD COLUMN IF NOT EXISTS radius_rejects bigint;
-- never answered
ALTER TABLE router_lan_scans ADD COLUMN IF NOT EXISTS radius_timeouts bigint;
-- answered, but the router could not accept the answer
ALTER TABLE router_lan_scans ADD COLUMN IF NOT EXISTS radius_bad_replies bigint;
-- what the router says about its RADIUS entry when something is wrong with it, or
-- 'NO_RADIUS_ENTRY' when the hotspot has no RADIUS server set
ALTER TABLE router_lan_scans ADD COLUMN IF NOT EXISTS radius_note varchar(160);
