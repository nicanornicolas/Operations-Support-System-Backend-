-- =============================================================================
-- V2026091701: Formalize TV service type & CPE schema
--  ADR-01  : net_packages.service_type (TV = standalone prepaid).
--  ADR-02  : customer_devices decoupled from PPPoE (service_type + package_id);
--            customer_idxno stays NOT NULL (guest profiles preserve RLS/ledger).
--  ADR-03  : network_routers CPE columns; parent anchor = existing
--            parent_mikrotik_id (network_device.id) - no parallel parent_nas_id.
--  C-07    : network_device.arp_discovery_enabled (quarantine ARP sweeps by default).
--  C-13/C-14: router_role/sub_location/suffix_letter already exist (V2026091001)
--            and are NOT re-added here.
-- Idempotent: safe to re-run.
-- =============================================================================

-- 1. net_packages: formal service_type discriminator (aligned to ServiceType enum)
ALTER TABLE net_packages ADD COLUMN IF NOT EXISTS service_type VARCHAR(20) DEFAULT 'HOTSPOT';

UPDATE net_packages SET service_type = 'TV' WHERE UPPER(package_category) = 'TV';

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'net_packages'::regclass
          AND conname = 'chk_net_packages_service_type'
    ) THEN
        ALTER TABLE net_packages ADD CONSTRAINT chk_net_packages_service_type
            CHECK (service_type IN ('HOTSPOT', 'TV', 'PPPOE', 'ENTERPRISE', 'GENERIC'));
    END IF;
END $$;

-- 2. customer_devices: decouple from PPPoE; customer_idxno remains NOT NULL
ALTER TABLE customer_devices
    ADD COLUMN IF NOT EXISTS service_type VARCHAR(20) DEFAULT 'HOTSPOT',
    ADD COLUMN IF NOT EXISTS package_id BIGINT REFERENCES net_packages(idxno) ON DELETE SET NULL;

-- 3. network_device: ARP discovery quarantine toggle.
--    DEFAULT FALSE protects new installs from ARP sweep churn (C-07), while the
--    backfill preserves pre-change discovery behavior for existing NASes so the
--    roll-out does not silently stop downstream-router/NMS topology discovery.
ALTER TABLE network_device ADD COLUMN IF NOT EXISTS arp_discovery_enabled BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE network_device SET arp_discovery_enabled = TRUE WHERE arp_discovery_enabled IS DISTINCT FROM TRUE;

-- 4. network_routers: CPE correlation columns (reuse parent_mikrotik_id as the NAS anchor)
ALTER TABLE network_routers
    ADD COLUMN IF NOT EXISTS cpe_mac_address VARCHAR(20),
    ADD COLUMN IF NOT EXISTS bound_pppoe_username VARCHAR(100),
    ADD COLUMN IF NOT EXISTS bound_customer_id UUID;

CREATE INDEX IF NOT EXISTS idx_network_routers_cpe_mac ON network_routers(cpe_mac_address);