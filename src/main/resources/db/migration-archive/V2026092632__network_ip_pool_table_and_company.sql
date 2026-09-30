-- =============================================================================
-- V2026092632: IP pool register (network_ip_pool) + tenant ownership
--
--   network_ip_pool was created by hand in dev and by no repo migration. This
--   reproduces the live dev schema (checked with \d on ibsdb, 2026-09-26) and is
--   a no-op where it exists. It then adds company_id so GET /network/ip-pools can
--   be tenant scoped (BACKEND_API_CONCERNS #18):
--     owner company = COALESCE(network_ip_pool.company_id, network_device.company_id)
--   A pool with neither is unowned and only visible to an unscoped SYSADMIN.
--   Backfill copies the owning device's company where the pool has none.
-- =============================================================================

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_type WHERE typname = 'network_ip_pool_service_type') THEN
        CREATE TYPE network_ip_pool_service_type AS ENUM
            ('HOTSPOT', 'PPPOE_WAN', 'WIREGUARD', 'TV', 'LOOPBACK');
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS network_ip_pool (
    pool_id           BIGSERIAL PRIMARY KEY,
    pool_name         VARCHAR(120)                 NOT NULL,
    subnet            CIDR                         NOT NULL,
    gateway           INET,
    service_type      network_ip_pool_service_type NOT NULL,
    network_device_id BIGINT,
    total_ips         INTEGER                      NOT NULL DEFAULT 0,
    used_ips          INTEGER                      NOT NULL DEFAULT 0,
    last_probed_at    TIMESTAMPTZ,
    CONSTRAINT uq_network_ip_pool_name_device UNIQUE (pool_name, network_device_id)
);

CREATE INDEX IF NOT EXISTS idx_network_ip_pool_device ON network_ip_pool (network_device_id);
CREATE INDEX IF NOT EXISTS idx_network_ip_pool_service_type ON network_ip_pool (service_type);

DO $$
BEGIN
    IF to_regclass('public.network_device') IS NOT NULL
       AND NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'network_ip_pool_network_device_id_fkey') THEN
        ALTER TABLE network_ip_pool ADD CONSTRAINT network_ip_pool_network_device_id_fkey
            FOREIGN KEY (network_device_id) REFERENCES network_device (id);
    END IF;
END $$;

ALTER TABLE network_ip_pool ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
CREATE INDEX IF NOT EXISTS idx_network_ip_pool_company ON network_ip_pool (company_id);

DO $$
BEGIN
    IF to_regclass('public.network_device') IS NOT NULL THEN
        UPDATE network_ip_pool p
           SET company_id = nd.company_id
          FROM network_device nd
         WHERE nd.id = p.network_device_id
           AND p.company_id IS NULL
           AND nd.company_id IS NOT NULL;
    END IF;
END $$;

-- Pools whose owner cannot be derived stay visible only to an unscoped SYSADMIN.
-- They are not guessed into a tenant; the deploy log names them so an operator
-- can assign them:  UPDATE network_ip_pool SET company_id = '<CODE>' WHERE pool_id IN (...);
DO $$
DECLARE
    unowned TEXT;
BEGIN
    IF to_regclass('public.network_device') IS NULL THEN
        RETURN;
    END IF;
    SELECT string_agg(p.pool_id || ':' || p.pool_name, ', ' ORDER BY p.pool_id) INTO unowned
      FROM network_ip_pool p
      LEFT JOIN network_device nd ON nd.id = p.network_device_id
     WHERE COALESCE(p.company_id, nd.company_id) IS NULL;
    IF unowned IS NOT NULL THEN
        RAISE WARNING 'network_ip_pool rows with no derivable owner (SYSADMIN-only until company_id is set): %', unowned;
    END IF;
END $$;
