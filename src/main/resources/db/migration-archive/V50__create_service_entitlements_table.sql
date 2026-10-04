CREATE EXTENSION IF NOT EXISTS "pgcrypto";

CREATE TABLE IF NOT EXISTS service_entitlements (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    entitlement_code VARCHAR(50) UNIQUE NOT NULL,
    customer_id BIGINT NOT NULL,
    service_order_id UUID NOT NULL REFERENCES service_orders(id),
    package_id BIGINT,
    pppoe_package_id UUID,
    service_type VARCHAR(20) NOT NULL,
    device_class VARCHAR(20) DEFAULT 'PHONE',
    router_id BIGINT NOT NULL,
    station_id BIGINT,
    mac_address VARCHAR(30),
    ip_address VARCHAR(50),
    starts_at TIMESTAMP NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    total_quota_bytes BIGINT DEFAULT 0,
    used_quota_bytes BIGINT DEFAULT 0,
    status VARCHAR(30) NOT NULL DEFAULT 'AUTHORIZED',
    company_id UUID NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_entitlements_customer ON service_entitlements(customer_id);
CREATE INDEX IF NOT EXISTS idx_entitlements_status ON service_entitlements(status);
CREATE INDEX IF NOT EXISTS idx_entitlements_router_mac ON service_entitlements(router_id, mac_address);
CREATE INDEX IF NOT EXISTS idx_entitlements_dates ON service_entitlements(starts_at, expires_at);
CREATE INDEX IF NOT EXISTS idx_entitlements_order ON service_entitlements(service_order_id);
