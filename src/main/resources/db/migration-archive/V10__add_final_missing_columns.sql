-- V10: add remaining columns for tickets and hotspot_session

-- tickets - add station_id
ALTER TABLE tickets ADD COLUMN IF NOT EXISTS station_id VARCHAR(50);

-- hotspot_session - add data columns that are in entity but not in table
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS data_uploaded_bytes BIGINT;
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS data_downloaded_bytes BIGINT;