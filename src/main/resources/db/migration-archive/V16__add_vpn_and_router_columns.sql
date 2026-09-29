-- V16: Add VPN and router credential columns to network_routers
-- Ported from reference repo V8 and V10

ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS router_username VARCHAR(100);
ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS router_password TEXT;
ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS vpn_ip VARCHAR(50);
ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS wireguard_public_key VARCHAR(100);