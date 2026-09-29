ALTER TABLE users
    ADD COLUMN IF NOT EXISTS investor_id UUID,
    ADD COLUMN IF NOT EXISTS region_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_users_investor ON users(investor_id);
CREATE INDEX IF NOT EXISTS idx_users_region ON users(region_id);
