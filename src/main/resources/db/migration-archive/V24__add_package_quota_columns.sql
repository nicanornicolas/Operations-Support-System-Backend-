-- Add RADIUS quota columns to existing package tables
-- Using IF NOT EXISTS for idempotency

-- For PPPoE packages
ALTER TABLE pppoe_packages
    ADD COLUMN IF NOT EXISTS idle_timeout_seconds INTEGER DEFAULT 600,
    ADD COLUMN IF NOT EXISTS acct_interim_interval_seconds INTEGER DEFAULT 300,
    ADD COLUMN IF NOT EXISTS data_cap_mb BIGINT DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS login_time_window VARCHAR(100) DEFAULT NULL;

-- For Hotspot/Generic packages
ALTER TABLE net_packages
    ADD COLUMN IF NOT EXISTS idle_timeout_seconds INTEGER DEFAULT 300,
    ADD COLUMN IF NOT EXISTS acct_interim_interval_seconds INTEGER DEFAULT 60,
    ADD COLUMN IF NOT EXISTS data_cap_mb BIGINT DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS login_time_window VARCHAR(100) DEFAULT NULL;

-- Create indexes for performance on new columns (if needed in future queries)
CREATE INDEX IF NOT EXISTS idx_pppoe_packages_idle_timeout 
    ON pppoe_packages(idle_timeout_seconds) 
    WHERE idle_timeout_seconds IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_net_packages_idle_timeout 
    ON net_packages(idle_timeout_seconds) 
    WHERE idle_timeout_seconds IS NOT NULL;
