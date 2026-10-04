-- V17: Upgrade tunnel_ip_seq to 16-bit range for ISP-scale WireGuard provisioning
-- Ported from reference repo V10

ALTER SEQUENCE tunnel_ip_seq MAXVALUE 65534;

COMMENT ON SEQUENCE tunnel_ip_seq IS 'Generates sequential IDs for WireGuard tunnel IPs in 10.8.0.0/16 range (max 65534)';