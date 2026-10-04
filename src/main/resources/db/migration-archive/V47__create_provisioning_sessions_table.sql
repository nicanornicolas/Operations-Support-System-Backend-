CREATE EXTENSION IF NOT EXISTS "pgcrypto";

CREATE TABLE IF NOT EXISTS provisioning_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    session_token_id VARCHAR(100) UNIQUE NOT NULL,
    device_id BIGINT NOT NULL,
    company_id VARCHAR(50) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    bootstrap_origin VARCHAR(255) NOT NULL,
    wireguard_public_key VARCHAR(100),
    encrypted_wireguard_private_key TEXT,
    vpn_ip VARCHAR(50) NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    delivered_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_provisioning_sessions_token ON provisioning_sessions(session_token_id);
CREATE INDEX IF NOT EXISTS idx_provisioning_sessions_device ON provisioning_sessions(device_id);
CREATE INDEX IF NOT EXISTS idx_provisioning_sessions_status ON provisioning_sessions(status);
