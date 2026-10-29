-- =============================================================================
-- V2026102301 — What the office chose for one zero-touch provisioning run.
--
-- expected_uplink: the internet port the office typed or picked, or NULL. The router
--   finds its uplink itself (the route it fetched the script over); when this is set
--   the script stops without changing anything unless the uplink uses this interface.
--   Kept per run, never taken from network_routers.interface_uplink, which holds
--   'ether1' for every router linked before this change.
-- downlink_interfaces: comma-separated ports (e.g. 'ether7,ether8') that hand the
--   internet on to another router over a routed link, outside the customer bridge.
--
-- Additive and idempotent. The table is already under row security (wave 4); new
-- columns need no policy change.
-- =============================================================================

ALTER TABLE provisioning_sessions ADD COLUMN IF NOT EXISTS expected_uplink varchar(32);
ALTER TABLE provisioning_sessions ADD COLUMN IF NOT EXISTS downlink_interfaces varchar(160);
