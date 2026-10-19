-- Router uplink checks (BE-26): is each router's internet source working?
--
-- Why: on most sites the internet comes from Starlink. When it fails or crawls (under about
-- 0.1 Mbps), customers cannot finish a purchase, and the system could not tell that apart from a
-- router with no power or a broken management tunnel. On 17-18 Oct the two Tukutane routers went
-- silent for 12 hours and the routers page showed their last 96 and 129 sessions as current.
--
-- router_uplink_checks  one row per check of a router, every minute, kept 14 days. A check reads
--                       the WireGuard handshake and public endpoint on the server, the RADIUS
--                       activity of the router, and, when the tunnel is up, the router's own view:
--                       default route, WAN link, pings to the internet, WAN traffic.
--
-- Additive and idempotent.

CREATE TABLE IF NOT EXISTS router_uplink_checks (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          uuid NOT NULL REFERENCES companies(id),
    company_id         varchar(50) NOT NULL,
    router_idxno       bigint NOT NULL,
    checked_at         timestamptz NOT NULL DEFAULT now(),
    -- AUTO (the collector, every minute) or MANUAL (someone pressed "Check now")
    check_kind         varchar(10) NOT NULL DEFAULT 'AUTO',
    checked_by         varchar(100),
    -- UP, DEGRADED, TUNNEL_FAULT, DOWN or UNKNOWN; reason says why in plain words
    status             varchar(20) NOT NULL,
    reason             varchar(300),
    tunnel_ip          varchar(45),
    -- the router's public address as WireGuard last saw it, and its provider (ipinfo.io)
    public_ip          varchar(45),
    provider           varchar(120),
    -- seconds since the last WireGuard handshake; NULL = never, or not a peer
    handshake_age_s    integer,
    -- seconds since the router last sent RADIUS accounting; NULL = none in the last two days
    radius_age_s       integer,
    radius_online      integer,
    -- the router's own check; NULL when it could not be run (see probe_error)
    default_route_ok   boolean,
    wan_running        boolean,
    ping_loss_pct      smallint,
    ping_avg_ms        integer,
    wan_rx_bps         bigint,
    wan_tx_bps         bigint,
    probe_error        varchar(300),
    CONSTRAINT ck_router_uplink_checks_status
        CHECK (status IN ('UP', 'DEGRADED', 'TUNNEL_FAULT', 'DOWN', 'UNKNOWN')),
    CONSTRAINT fk_router_uplink_checks_router FOREIGN KEY (tenant_id, router_idxno)
        REFERENCES network_routers (tenant_id, idxno) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_router_uplink_checks_router_time ON router_uplink_checks (router_idxno, checked_at DESC);
CREATE INDEX IF NOT EXISTS idx_router_uplink_checks_tenant ON router_uplink_checks (tenant_id);

DROP TRIGGER IF EXISTS trg_stamp_tenant ON router_uplink_checks;
CREATE TRIGGER trg_stamp_tenant BEFORE INSERT ON router_uplink_checks
    FOR EACH ROW EXECUTE FUNCTION app.stamp_tenant();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, DELETE ON router_uplink_checks TO ibs_app;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
        GRANT SELECT ON router_uplink_checks TO ibs_readonly_platform;
    END IF;
END $$;

CALL app.secure_tenant_table('router_uplink_checks');
