-- =============================================================================
-- Hotspot accounts: one account per device (MAC address) per company.
--
-- Created automatically the first time a device PAYS for a hotspot package (from this
-- release on; older purchases are not converted). Every later purchase from that device is
-- linked to the same account, so staff can see one customer's history, extend one device,
-- and later message customers by company, station or router.
--
--   username   company alias + a number (BDK1001), unique
--   pin        4 digits, sent by SMS, stored encrypted (the API can show it to staff)
--   phone      the last phone that paid for this device (one phone may own many devices)
--
-- hotspot_session.account_id links each purchase to its account (filled by the API).
-- Additive and idempotent. Nothing existing is changed.
-- =============================================================================

CREATE SEQUENCE IF NOT EXISTS hotspot_account_no_seq START WITH 1001;

CREATE TABLE IF NOT EXISTS hotspot_accounts (
    id               bigserial    PRIMARY KEY,
    tenant_id        uuid         NOT NULL REFERENCES companies(id),
    username         varchar(40)  NOT NULL,
    mac_address      varchar(17)  NOT NULL,                 -- AA:BB:CC:DD:EE:FF
    phone            varchar(20),                           -- 2547XXXXXXXX
    pin_encrypted    text         NOT NULL,
    status           varchar(12)  NOT NULL DEFAULT 'ACTIVE',
    first_router_id  bigint,                                -- network_device.id where first seen
    last_router_id   bigint,
    station_id       varchar(50),
    payments_count   integer      NOT NULL DEFAULT 0,
    total_paid       numeric(12,2) NOT NULL DEFAULT 0,
    first_seen_at    timestamp    NOT NULL DEFAULT now(),
    last_payment_at  timestamp,
    credentials_sent_at timestamp,
    created_via      varchar(20)  NOT NULL DEFAULT 'PAYMENT',
    created_at       timestamp    NOT NULL DEFAULT now(),
    updated_at       timestamp,
    CONSTRAINT ck_hotspot_accounts_status CHECK (status IN ('ACTIVE', 'BLOCKED')),
    CONSTRAINT ck_hotspot_accounts_mac CHECK (mac_address ~ '^([0-9A-F]{2}:){5}[0-9A-F]{2}$')
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_hotspot_accounts_mac      ON hotspot_accounts (tenant_id, mac_address);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hotspot_accounts_username ON hotspot_accounts (lower(username));
CREATE INDEX IF NOT EXISTS ix_hotspot_accounts_phone  ON hotspot_accounts (tenant_id, phone);
CREATE INDEX IF NOT EXISTS ix_hotspot_accounts_router ON hotspot_accounts (tenant_id, last_router_id);

ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS account_id bigint;
CREATE INDEX IF NOT EXISTS ix_hotspot_session_account ON hotspot_session (account_id) WHERE account_id IS NOT NULL;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE ON hotspot_accounts TO ibs_app;
        GRANT USAGE, SELECT ON SEQUENCE hotspot_accounts_id_seq, hotspot_account_no_seq TO ibs_app;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
        GRANT SELECT ON hotspot_accounts TO ibs_readonly_platform;
    END IF;
END $$;

CALL app.secure_tenant_table('hotspot_accounts');
