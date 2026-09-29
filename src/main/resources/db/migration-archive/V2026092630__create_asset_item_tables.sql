-- =============================================================================
-- V2026092630: Equipment asset register (asset_item, asset_item_history)
--
--   These tables were created by hand in dev (Flyway is disabled there) and no
--   repo migration created them, so a fresh environment had no equipment schema.
--   This migration reproduces the live dev schema exactly (checked with \d on
--   ibsdb, 2026-09-26) and is a no-op where it already exists:
--     - enums via DO blocks guarded by pg_type
--     - CREATE TABLE / INDEX IF NOT EXISTS
--     - foreign keys added only when the referenced table exists and the named
--       constraint is not already there (the referenced tables live in the
--       external baseline, not in a repo migration)
--
--   Enum values are the public API contract (BACKEND_API_CONCERNS #11). They are
--   append-only: never rename or remove a value.
-- =============================================================================

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_type WHERE typname = 'asset_item_type') THEN
        CREATE TYPE asset_item_type AS ENUM
            ('ROUTER', 'SWITCH', 'CPE_MODEM', 'ONU', 'ANTENNA', 'SMART_TV', 'WIFI_AP', 'CABLE');
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_type WHERE typname = 'asset_item_status') THEN
        CREATE TYPE asset_item_status AS ENUM
            ('IN_STOCK', 'INSTALLED', 'RETURNED', 'DAMAGED', 'SOLD', 'RMA');
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS asset_item (
    asset_id                    BIGSERIAL PRIMARY KEY,
    asset_tag                   VARCHAR(100)      NOT NULL,
    asset_type                  asset_item_type   NOT NULL,
    model                       VARCHAR(120),
    serial_number               VARCHAR(160)      NOT NULL,
    cost_price                  NUMERIC(19, 2)    NOT NULL DEFAULT 0,
    paid_so_far                 NUMERIC(19, 2)    NOT NULL DEFAULT 0,
    status                      asset_item_status NOT NULL DEFAULT 'IN_STOCK',
    acquired_at                 DATE,
    company_id                  VARCHAR(50),
    station_id                  VARCHAR(50),
    assigned_to_user_idxno      BIGINT,
    linked_network_device_id    BIGINT,
    linked_network_router_idxno BIGINT,
    linked_customer_device_id   BIGINT,
    created_at                  TIMESTAMP         NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                  TIMESTAMP         NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT asset_item_asset_tag_key UNIQUE (asset_tag),
    CONSTRAINT asset_item_serial_number_key UNIQUE (serial_number)
);

CREATE INDEX IF NOT EXISTS idx_asset_item_assigned_user ON asset_item (assigned_to_user_idxno);
CREATE INDEX IF NOT EXISTS idx_asset_item_status ON asset_item (status);
CREATE INDEX IF NOT EXISTS idx_asset_item_type ON asset_item (asset_type);

CREATE TABLE IF NOT EXISTS asset_item_history (
    history_id BIGSERIAL PRIMARY KEY,
    asset_id   BIGINT            NOT NULL,
    action     VARCHAR(40)       NOT NULL,
    status     asset_item_status,
    snapshot   JSONB             NOT NULL,
    created_at TIMESTAMP         NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT asset_item_history_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES asset_item (asset_id)
);

CREATE INDEX IF NOT EXISTS idx_asset_item_history_asset ON asset_item_history (asset_id, created_at DESC);

DO $$
BEGIN
    IF to_regclass('public.users') IS NOT NULL
       AND NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'asset_item_assigned_to_user_idxno_fkey') THEN
        ALTER TABLE asset_item ADD CONSTRAINT asset_item_assigned_to_user_idxno_fkey
            FOREIGN KEY (assigned_to_user_idxno) REFERENCES users (idxno);
    END IF;
    IF to_regclass('public.customer_devices') IS NOT NULL
       AND NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'asset_item_linked_customer_device_id_fkey') THEN
        ALTER TABLE asset_item ADD CONSTRAINT asset_item_linked_customer_device_id_fkey
            FOREIGN KEY (linked_customer_device_id) REFERENCES customer_devices (idxno);
    END IF;
    IF to_regclass('public.network_device') IS NOT NULL
       AND NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'asset_item_linked_network_device_id_fkey') THEN
        ALTER TABLE asset_item ADD CONSTRAINT asset_item_linked_network_device_id_fkey
            FOREIGN KEY (linked_network_device_id) REFERENCES network_device (id);
    END IF;
    IF to_regclass('public.network_routers') IS NOT NULL
       AND NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'asset_item_linked_network_router_idxno_fkey') THEN
        ALTER TABLE asset_item ADD CONSTRAINT asset_item_linked_network_router_idxno_fkey
            FOREIGN KEY (linked_network_router_idxno) REFERENCES network_routers (idxno);
    END IF;
END $$;
