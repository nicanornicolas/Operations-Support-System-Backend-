-- Router observability: a snapshot is now also written when the router does not answer
-- (reachable = false), so uptime and incidents can be read from this table, and each
-- snapshot carries packet loss, disk, RouterOS version and the WAN bit rate.
ALTER TABLE public.router_health_snapshots
    ADD COLUMN IF NOT EXISTS reachable boolean NOT NULL DEFAULT true,
    ADD COLUMN IF NOT EXISTS packet_loss_pct integer,
    ADD COLUMN IF NOT EXISTS total_disk bigint,
    ADD COLUMN IF NOT EXISTS free_disk bigint,
    ADD COLUMN IF NOT EXISTS routeros_version character varying(60),
    ADD COLUMN IF NOT EXISTS wan_rx_bps bigint,
    ADD COLUMN IF NOT EXISTS wan_tx_bps bigint;

CREATE INDEX IF NOT EXISTS idx_router_health_snapshots_router_created
    ON public.router_health_snapshots (router_id, created_at DESC);
