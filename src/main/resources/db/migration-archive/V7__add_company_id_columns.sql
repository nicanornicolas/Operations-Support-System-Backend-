-- V7: add company_id to network_device and hotspot_session tables
ALTER TABLE network_device ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);