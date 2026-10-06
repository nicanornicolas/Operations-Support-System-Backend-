-- =============================================================================
-- V2026100504 — One register of WireGuard tunnel addresses in use.
--
-- The allocator used to look only at network_device.vpn_ip. Addresses held by
-- network_routers, by provisioning sessions, in network_device.ip_address, or by peers
-- added on the server by hand were invisible to it, so a new router could be given an
-- address that is already live (10.8.0.2 on 2026-10-05).
--
-- vpn_ip_allocation is the single register. An address is taken by inserting its row;
-- the primary key makes two holders of one address impossible. The table belongs to
-- the platform, not to a company: an address must be unique across all companies, so
-- it carries no tenant_id and must stay out of row security.
--
-- Additive and idempotent.
-- =============================================================================

CREATE TABLE IF NOT EXISTS vpn_ip_allocation (
    address    varchar(15) PRIMARY KEY,
    holder     varchar(150),
    -- ALLOCATED (given out by ibs-api) | RECORDED (seen on a device or router row)
    -- | SERVER_PEER (seen on the WireGuard interface) | RESERVED (set aside by hand)
    source     varchar(20) NOT NULL,
    created_at timestamp without time zone NOT NULL DEFAULT now()
);

-- Explicit, because default privileges only cover tables created by the migrator role.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON vpn_ip_allocation TO ibs_app;
    END IF;
END $$;

-- Any address written to a device or router row is recorded, whichever code path or
-- manual SQL wrote it. SECURITY DEFINER: the register must be complete even when the
-- writer is bound to one company.
CREATE OR REPLACE FUNCTION trg_record_vpn_ip_allocation() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp
    AS $$
DECLARE
    candidate text;
BEGIN
    FOREACH candidate IN ARRAY ARRAY[NEW.vpn_ip::text, NEW.ip_address::text] LOOP
        candidate := split_part(btrim(coalesce(candidate, '')), '/', 1);
        IF candidate ~ '^\d{1,3}(\.\d{1,3}){3}$' THEN
            INSERT INTO vpn_ip_allocation (address, holder, source)
            VALUES (candidate, left(TG_TABLE_NAME || ':' || coalesce(NEW.name, ''), 150), 'RECORDED')
            ON CONFLICT (address) DO NOTHING;
        END IF;
    END LOOP;
    RETURN NULL;
END;
$$;

DROP TRIGGER IF EXISTS trg_network_device_vpn_ip_insert ON network_device;
CREATE TRIGGER trg_network_device_vpn_ip_insert AFTER INSERT ON network_device
    FOR EACH ROW EXECUTE FUNCTION trg_record_vpn_ip_allocation();

DROP TRIGGER IF EXISTS trg_network_device_vpn_ip_update ON network_device;
CREATE TRIGGER trg_network_device_vpn_ip_update AFTER UPDATE ON network_device
    FOR EACH ROW
    WHEN (NEW.vpn_ip IS DISTINCT FROM OLD.vpn_ip OR NEW.ip_address IS DISTINCT FROM OLD.ip_address)
    EXECUTE FUNCTION trg_record_vpn_ip_allocation();

DROP TRIGGER IF EXISTS trg_network_routers_vpn_ip_insert ON network_routers;
CREATE TRIGGER trg_network_routers_vpn_ip_insert AFTER INSERT ON network_routers
    FOR EACH ROW EXECUTE FUNCTION trg_record_vpn_ip_allocation();

DROP TRIGGER IF EXISTS trg_network_routers_vpn_ip_update ON network_routers;
CREATE TRIGGER trg_network_routers_vpn_ip_update AFTER UPDATE ON network_routers
    FOR EACH ROW
    WHEN (NEW.vpn_ip IS DISTINCT FROM OLD.vpn_ip OR NEW.ip_address IS DISTINCT FROM OLD.ip_address)
    EXECUTE FUNCTION trg_record_vpn_ip_allocation();

-- Addresses already in the database.
INSERT INTO vpn_ip_allocation (address, holder, source)
SELECT DISTINCT ON (address) address, left(holder, 150), 'RECORDED'
FROM (
    SELECT split_part(btrim(vpn_ip), '/', 1) AS address, 'network_device:' || name AS holder FROM network_device
    UNION ALL
    SELECT split_part(btrim(ip_address), '/', 1), 'network_device:' || name FROM network_device
    UNION ALL
    SELECT split_part(btrim(vpn_ip), '/', 1), 'network_routers:' || name FROM network_routers
    UNION ALL
    SELECT split_part(btrim(ip_address), '/', 1), 'network_routers:' || name FROM network_routers
    UNION ALL
    SELECT split_part(btrim(vpn_ip), '/', 1), 'provisioning_sessions:' || device_id FROM provisioning_sessions
) known
WHERE address ~ '^\d{1,3}(\.\d{1,3}){3}$'
ORDER BY address
ON CONFLICT (address) DO NOTHING;

-- The controller, and the peers on the production WireGuard interface (wg0) on
-- 2026-10-05. Some of them have no row in the database.
INSERT INTO vpn_ip_allocation (address, holder, source) VALUES
    ('10.8.0.1',   'controller',               'RESERVED'),
    ('10.8.0.2',   'wg0 peer 2026-10-05',      'SERVER_PEER'),
    ('10.8.1.1',   'wg0 peer 2026-10-05',      'SERVER_PEER'),
    ('10.8.1.3',   'wg0 peer 2026-10-05',      'SERVER_PEER'),
    ('10.8.1.5',   'wg0 peer 2026-10-05',      'SERVER_PEER'),
    ('10.8.1.10',  'wg0 peer 2026-10-05',      'SERVER_PEER'),
    ('10.8.1.11',  'wg0 peer 2026-10-05',      'SERVER_PEER'),
    ('10.8.2.1',   'wg0 peer 2026-10-05',      'SERVER_PEER'),
    ('10.8.3.1',   'wg0 peer 2026-10-05',      'SERVER_PEER'),
    ('10.8.4.1',   'wg0 peer 2026-10-05',      'SERVER_PEER'),
    ('10.8.5.1',   'wg0 peer 2026-10-05',      'SERVER_PEER'),
    ('10.8.250.1', 'wg0 peer 2026-10-05',      'SERVER_PEER')
ON CONFLICT (address) DO NOTHING;
