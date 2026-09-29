ALTER TABLE pppoe_accounts ADD COLUMN IF NOT EXISTS disconnect_attempted_at TIMESTAMP NULL;
ALTER TABLE pppoe_accounts ADD COLUMN IF NOT EXISTS disconnect_confirmed_at TIMESTAMP NULL;
ALTER TABLE pppoe_accounts ADD COLUMN IF NOT EXISTS disconnect_attempt_count INTEGER NOT NULL DEFAULT 0;
