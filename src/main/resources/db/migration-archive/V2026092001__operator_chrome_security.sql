-- V2026092001 — Track 6: Operator Chrome
-- Omni-Search indexes (pg_trgm) + additive settings key-value store.
-- No compensation columns needed: whole-day credits operate on existing columns.

-- ================= 1. Omni-search indexes =================
-- Ops prerequisite: the Flyway role (or DBA out-of-band) must be able to
-- CREATE EXTENSION pg_trgm. The IF NOT EXISTS guard keeps this idempotent
-- either way.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Subscribers (users): name trigram + phone trigram (substring/prefix).
-- Email has a unique btree already, so email matching uses a prefix scan.
CREATE INDEX IF NOT EXISTS idx_users_name_trgm ON users
  USING gin ((fname || ' ' || COALESCE(middle_name, '') || ' ' || COALESCE(other_name, '')) gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_users_phone_trgm ON users USING gin (phone_number gin_trgm_ops);

-- CPE devices (customer_devices): device-name trigram; mac_address carries a
-- unique btree already (normalized-exact search uses it directly).
CREATE INDEX IF NOT EXISTS idx_customer_devices_name_trgm ON customer_devices USING gin (device_name gin_trgm_ops);

-- Routers: NAS surface (network_device) plus discovery rows (network_routers).
CREATE INDEX IF NOT EXISTS idx_network_device_name_trgm ON network_device USING gin (name gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_network_device_vpn ON network_device(vpn_ip);
CREATE INDEX IF NOT EXISTS idx_network_routers_name_trgm ON network_routers USING gin (name gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_network_routers_ip ON network_routers(ip_address);
CREATE INDEX IF NOT EXISTS idx_network_routers_vpn ON network_routers(vpn_ip);

-- Payments: receipts + checkout ids (trigram) + payer-number prefix.
CREATE INDEX IF NOT EXISTS idx_trigger_payments_receipt_trgm  ON trigger_payments USING gin (mpesa_receipt gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_trigger_payments_checkout_trgm ON trigger_payments USING gin (checkout_request_id gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_trigger_payments_cust_nbr      ON trigger_payments(customer_number);
CREATE INDEX IF NOT EXISTS idx_pppoe_payments_receipt_trgm    ON pppoe_payments USING gin (mpesa_receipt gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_pppoe_payments_checkout_trgm   ON pppoe_payments USING gin (checkout_request_id gin_trgm_ops);

-- Tickets
CREATE INDEX IF NOT EXISTS idx_tickets_number_trgm ON tickets USING gin (ticket_number gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_tickets_title_trgm  ON tickets USING gin (title gin_trgm_ops);

-- ================= 2. Settings key-value store (Phase 3) =================
CREATE TABLE IF NOT EXISTS app_settings (
    key          VARCHAR(100) PRIMARY KEY,
    value        TEXT,
    value_type   VARCHAR(20)  NOT NULL DEFAULT 'STRING',  -- STRING|BOOL|INT|SECRET|URL
    is_secret    BOOLEAN      NOT NULL DEFAULT FALSE,
    description  TEXT,
    updated_by   VARCHAR(100),
    updated_at   TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_app_settings_type ON app_settings(value_type);

INSERT INTO app_settings (key, value, value_type, description)
VALUES ('outage.compensation.notify-by-default', 'true', 'BOOL',
        'Notify affected subscribers via SMS when compensating an outage (default on)')
ON CONFLICT (key) DO NOTHING;