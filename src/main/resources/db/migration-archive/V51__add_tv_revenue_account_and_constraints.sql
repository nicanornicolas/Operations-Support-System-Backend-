-- Note: Account 4130 already seeded in V27, no INSERT needed

-- Update service_orders check constraint to include TV
ALTER TABLE service_orders DROP CONSTRAINT IF EXISTS chk_service_type;
ALTER TABLE service_orders ADD CONSTRAINT chk_service_type
    CHECK (service_type IN ('HOTSPOT', 'PPPOE', 'TV', 'ENTERPRISE', 'GENERIC'));
