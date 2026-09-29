-- V6_2: Create network_device table
CREATE TABLE IF NOT EXISTS network_device (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    ip_address VARCHAR(100) NOT NULL,
    port INTEGER,
    device_type VARCHAR(20),
    username VARCHAR(100),
    password TEXT,
    snmp_community VARCHAR(100),
    snmp_version VARCHAR(10),
    site VARCHAR(100),
    region VARCHAR(100),
    location VARCHAR(100),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    online BOOLEAN NOT NULL DEFAULT FALSE,
    api_authenticated BOOLEAN NOT NULL DEFAULT FALSE,
    health_detail VARCHAR(255),
    last_checked_at TIMESTAMP WITH TIME ZONE,
    last_seen_at TIMESTAMP WITH TIME ZONE,
    cpu_load VARCHAR(10),
    uptime VARCHAR(50),
    max_sessions INTEGER,
    current_sessions INTEGER,
    description TEXT,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    vpn_ip VARCHAR(50),
    wireguard_public_key VARCHAR(100) UNIQUE,
    wireguard_status VARCHAR(20),
    hotspot_subnet VARCHAR(20),
    jsonrecord JSONB,
    last_status_update TIMESTAMP WITH TIME ZONE,
    station_id VARCHAR(50),
    company_id VARCHAR(50)
);

CREATE INDEX IF NOT EXISTS idx_network_device_ip ON network_device(ip_address);
CREATE INDEX IF NOT EXISTS idx_network_device_company ON network_device(company_id);
CREATE INDEX IF NOT EXISTS idx_network_device_station ON network_device(station_id);
