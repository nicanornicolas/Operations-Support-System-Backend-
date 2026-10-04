-- V22__add_account_id_to_pppoe_subscriptions.sql
-- Add account_id column to pppoe_subscriptions table for PppoeAccount relationship

ALTER TABLE pppoe_subscriptions ADD COLUMN IF NOT EXISTS account_id UUID;

-- Add foreign key constraint if pppoe_accounts table exists
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'pppoe_accounts') THEN
        IF NOT EXISTS (
            SELECT 1 FROM pg_constraint WHERE conname = 'fk_pppoe_subscription_account'
        ) THEN
            ALTER TABLE pppoe_subscriptions ADD CONSTRAINT fk_pppoe_subscription_account
                FOREIGN KEY (account_id) REFERENCES pppoe_accounts(id) ON DELETE SET NULL;
        END IF;
    END IF;
END
$$;