-- Add a server-side provisioning secret for RADIUS credentials.
-- The previously used mpesaReceiptNumber / orderNumber values are externally
-- observable (SMS, dashboard, receipts) and must not be used as credentials.
ALTER TABLE service_orders ADD COLUMN provisioning_secret VARCHAR(64);
