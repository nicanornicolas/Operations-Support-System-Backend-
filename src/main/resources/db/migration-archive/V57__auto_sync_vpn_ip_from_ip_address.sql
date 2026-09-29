-- V57: Ensure vpn_ip always mirrors ip_address for zero-downtime routing

UPDATE network_routers
SET vpn_ip = BTRIM(ip_address)
WHERE (vpn_ip IS NULL OR TRIM(vpn_ip) = '') AND ip_address IS NOT NULL;

CREATE OR REPLACE FUNCTION trg_sync_network_routers_vpn_ip()
RETURNS TRIGGER AS $$
BEGIN
    IF NEW.vpn_ip IS NULL OR TRIM(NEW.vpn_ip) = '' THEN
        NEW.vpn_ip := BTRIM(NEW.ip_address);
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_network_routers_vpn_ip ON network_routers;

CREATE TRIGGER trg_network_routers_vpn_ip
BEFORE INSERT OR UPDATE ON network_routers
FOR EACH ROW
EXECUTE FUNCTION trg_sync_network_routers_vpn_ip();