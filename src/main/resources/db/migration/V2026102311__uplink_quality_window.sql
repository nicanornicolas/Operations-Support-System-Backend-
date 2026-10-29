-- Router uplink checks judged over a window, and the router's real uplink recorded.
--
-- Why: one burst of 3 pings a minute, judged alone, said "Internet up" for ADRINOLD-WESTLANDS
-- (Starlink) through evenings of 130-180 ms and lost pings in a third of its checks (20-22 Oct),
-- and "Internet poor: WAN port down" for BEDAK-UJAMAA 2, whose internet is a VLAN on its SFP port
-- while the ZTP list "ibs-wan" still named ether1. Checks now send 10 pings, the verdict is drawn
-- from the last 15 minutes of checks against the router's own latency when quiet, and the port the
-- default route really leaves by is stored beside the list, so a list that misses it can be shown.
--
-- New status SLOW: the router answers and has internet, but loses some pings or queues them.
--
-- Additive and idempotent. Rows stored before this have the new columns empty.

ALTER TABLE router_uplink_checks
    -- pings in the router's burst (3 before this migration), and the spread of their round trips
    ADD COLUMN IF NOT EXISTS ping_sent        smallint,
    ADD COLUMN IF NOT EXISTS ping_jitter_ms   integer,
    -- the port of the router's public endpoint as WireGuard saw it: a change is a reconnect
    ADD COLUMN IF NOT EXISTS endpoint_port    integer,
    -- the interface the router's active default route left by, and the "ibs-wan" list's members
    -- (comma-separated; '' = the router has no such list; NULL = not read)
    ADD COLUMN IF NOT EXISTS uplink_interface varchar(64),
    ADD COLUMN IF NOT EXISTS wan_list         varchar(200),
    -- the verdict's window: pings lost and mean round trip over the last 15 minutes, the router's
    -- quiet-time latency it was compared with, and endpoint changes in the window
    ADD COLUMN IF NOT EXISTS window_loss_pct  smallint,
    ADD COLUMN IF NOT EXISTS window_avg_ms    integer,
    ADD COLUMN IF NOT EXISTS baseline_ms      integer,
    ADD COLUMN IF NOT EXISTS reconnects       smallint;

ALTER TABLE router_uplink_checks DROP CONSTRAINT IF EXISTS ck_router_uplink_checks_status;
ALTER TABLE router_uplink_checks ADD CONSTRAINT ck_router_uplink_checks_status
    CHECK (status IN ('UP', 'SLOW', 'DEGRADED', 'TUNNEL_FAULT', 'DOWN', 'UNKNOWN'));
