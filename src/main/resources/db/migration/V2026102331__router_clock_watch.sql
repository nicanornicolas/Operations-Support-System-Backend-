-- Customer network watch: is the router's clock right?
--
-- Why: on 2026-10-23 ADRINOLD-WESTLANDS restarted and came back 4 h 57 min slow. Its NTP
-- client could not set it: the server name had been resolved to 192.168.0.1 during the
-- restart. Session records take their times from the router's clock, so every purchase
-- showed "Paid, not connected" and the dashboard "Online 0" while customers were online.
--
-- Each check now stores how far the router's clock is from the server's, what its NTP client
-- says, and when the check put the clock right.
--
-- Additive and idempotent. Rows written before this migration keep NULL here.

-- router time minus server time, in seconds (negative: the router is slow)
ALTER TABLE router_lan_scans ADD COLUMN IF NOT EXISTS clock_offset_seconds integer;
-- the NTP client's status as the router reports it (synchronized, waiting, ...); 'DISABLED'
-- when the client is off
ALTER TABLE router_lan_scans ADD COLUMN IF NOT EXISTS ntp_status varchar(40);
-- set when this check found the clock wrong and set it (and the time servers)
ALTER TABLE router_lan_scans ADD COLUMN IF NOT EXISTS clock_corrected boolean;
