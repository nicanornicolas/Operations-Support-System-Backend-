-- V9: add remaining missing columns

-- network_device - add station_id
ALTER TABLE network_device ADD COLUMN IF NOT EXISTS station_id VARCHAR(50);

-- hotspot_session - add station_id and concurrent_user_limit
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS station_id VARCHAR(50);
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS concurrent_user_limit INTEGER;

-- tickets - add pppoe related columns
ALTER TABLE tickets ADD COLUMN IF NOT EXISTS pppoe_account_id BIGINT;
ALTER TABLE tickets ADD COLUMN IF NOT EXISTS pppoe_account_status VARCHAR(50);
ALTER TABLE tickets ADD COLUMN IF NOT EXISTS pppoe_router_ip VARCHAR(50);
ALTER TABLE tickets ADD COLUMN IF NOT EXISTS pppoe_username VARCHAR(50);