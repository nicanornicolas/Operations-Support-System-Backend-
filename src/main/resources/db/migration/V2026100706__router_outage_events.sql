-- Router outage events (outage plan, phase 1).
--
-- network_outages existed but nothing wrote to it. From this release the router health
-- job opens a row when a router stops answering (4 checks in a row, about 2 minutes) and
-- closes it when the router answers again (2 checks in a row, about 1 minute).
-- This phase only records outages. Nothing is paused, credited or sent from these rows yet.
--
-- status:      IN_PROGRESS while the router is down, RESOLVED when it is back.
-- detected_by: PROBE for rows opened by the health job, MANUAL for rows entered by a person.
-- cause:       POWER_LOSS when the router's own uptime restarted during the outage,
--              LINK_LOSS when the router stayed on and only the connection to it was lost,
--              NULL while unknown (still open, or the router is back but its uptime has not
--              been read yet).

ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS detected_by VARCHAR(20) NOT NULL DEFAULT 'MANUAL';
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS cause VARCHAR(20);
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS router_restarted BOOLEAN;
-- last health check the router answered before the outage
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS last_seen_up_at TIMESTAMPTZ;
-- when the router started up again, worked out from its uptime after recovery
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS router_booted_at TIMESTAMPTZ;
-- good checks counted towards closing; kept here so a backend restart does not lose the count
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS recovery_probes INTEGER NOT NULL DEFAULT 0;
ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS recovery_started_at TIMESTAMPTZ;

-- A router has at most one open outage at a time.
CREATE UNIQUE INDEX IF NOT EXISTS uq_network_outages_open_router
    ON network_outages (router_idxno) WHERE status = 'IN_PROGRESS';

-- Hotspot sessions point at network_device; health checks run on network_routers. The link
-- between the two is network_device.router_id. Fill it where it is still empty and exactly
-- one router of the same company has the device's address.
UPDATE network_device d
SET router_id = r.idxno
FROM network_routers r
WHERE d.router_id IS NULL
  AND d.active
  AND r.tenant_id = d.tenant_id
  AND split_part(d.ip_address, '/', 1) IN (r.vpn_ip, r.ip_address)
  AND (SELECT count(*) FROM network_routers r2
       WHERE r2.tenant_id = d.tenant_id
         AND split_part(d.ip_address, '/', 1) IN (r2.vpn_ip, r2.ip_address)) = 1;
