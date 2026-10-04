-- Add MAC address and IP address columns to payment_intents table
-- This enables the entitlement service to create ServiceEntitlement with device info

ALTER TABLE payment_intents ADD COLUMN IF NOT EXISTS mac_address VARCHAR(30);
ALTER TABLE payment_intents ADD COLUMN IF NOT EXISTS ip_address VARCHAR(50);

CREATE INDEX IF NOT EXISTS idx_intents_mac ON payment_intents(mac_address);
