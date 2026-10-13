-- Customer network watch: what is happening on the wires and Wi-Fi between a MikroTik and
-- its customers. Read from the router every few minutes; nothing here changes billing.
--
-- Why: on ADRINOLD-WESTLANDS (found 2026-10-13) 23 access points were handing out their own
-- addresses (192.168.0.x) on the hotspot network. Customers who received one could not reach
-- the payment page or the internet, and nothing in the system showed it.
--
-- router_access_points  the access points seen behind each router (by MAC address), with
--                       the name a person gave them, when each was last seen, and when it
--                       was last caught acting as a DHCP server (it must never be one).
-- router_lan_scans      one row per check of a router: how many devices were on the hotspot,
--                       how many of them held an address the router did not give out, and
--                       how many unauthorised DHCP servers answered.
--
-- Additive and idempotent.

CREATE TABLE IF NOT EXISTS router_access_points (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id            uuid NOT NULL REFERENCES companies(id),
    company_id           varchar(50) NOT NULL,
    router_idxno         bigint NOT NULL,
    mac_address          varchar(17) NOT NULL,
    vendor               varchar(60),
    -- name or place given by a person, e.g. "Block B, 2nd floor"
    label                varchar(120),
    -- false = a person said this is not an access point, or not worth watching
    watched              boolean NOT NULL DEFAULT true,
    on_interface         varchar(60),
    first_seen_at        timestamptz NOT NULL DEFAULT now(),
    last_seen_at         timestamptz NOT NULL DEFAULT now(),
    -- last time this device answered as a DHCP server on the customer network
    dhcp_server_seen_at  timestamptz,
    updated_by           varchar(100),
    updated_at           timestamptz,
    CONSTRAINT uq_router_access_points_mac UNIQUE (router_idxno, mac_address),
    CONSTRAINT fk_router_access_points_router FOREIGN KEY (tenant_id, router_idxno)
        REFERENCES network_routers (tenant_id, idxno) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_router_access_points_tenant ON router_access_points (tenant_id);

CREATE TABLE IF NOT EXISTS router_lan_scans (
    id                  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id           uuid NOT NULL REFERENCES companies(id),
    company_id          varchar(50) NOT NULL,
    router_idxno        bigint NOT NULL,
    checked_at          timestamptz NOT NULL DEFAULT now(),
    -- false = the router could not be read; the counts are then NULL, never zero
    ok                  boolean NOT NULL,
    error               varchar(300),
    hotspot_hosts       integer,
    foreign_hosts       integer,
    rogue_dhcp_servers  integer,
    access_points_seen  integer,
    CONSTRAINT fk_router_lan_scans_router FOREIGN KEY (tenant_id, router_idxno)
        REFERENCES network_routers (tenant_id, idxno) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_router_lan_scans_router_time ON router_lan_scans (router_idxno, checked_at DESC);
CREATE INDEX IF NOT EXISTS idx_router_lan_scans_tenant ON router_lan_scans (tenant_id);

DROP TRIGGER IF EXISTS trg_stamp_tenant ON router_access_points;
CREATE TRIGGER trg_stamp_tenant BEFORE INSERT ON router_access_points
    FOR EACH ROW EXECUTE FUNCTION app.stamp_tenant();

DROP TRIGGER IF EXISTS trg_stamp_tenant ON router_lan_scans;
CREATE TRIGGER trg_stamp_tenant BEFORE INSERT ON router_lan_scans
    FOR EACH ROW EXECUTE FUNCTION app.stamp_tenant();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON router_access_points, router_lan_scans TO ibs_app;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
        GRANT SELECT ON router_access_points, router_lan_scans TO ibs_readonly_platform;
    END IF;
END $$;

CALL app.secure_tenant_table('router_access_points');
CALL app.secure_tenant_table('router_lan_scans');
