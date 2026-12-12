-- Anchor Bedak's router (10.8.1.11) to subnet 10.50.50.0/24
UPDATE network_device 
SET hotspot_subnet = '10.50.50.0/24',
    company_id = 'CMP-BDK-001'
WHERE ip_address = '10.8.1.11' AND active = true;

-- Verify
SELECT id, name, ip_address, hotspot_subnet, company_id 
FROM network_device 
WHERE active = true AND device_type ILIKE 'mikrotik';