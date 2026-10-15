-- Step 7 (stage 7.5): the same device may be registered with more than one company
-- (owner, 2026-10-13; it matches choice 5, a device's history is kept per company).
--
-- customer_devices.mac_address was unique across the platform, twice over (a constraint and
-- an index): a television or router registered with one company could not be registered
-- with another, and the refusal told the second company that the device is known elsewhere.
-- The address is now unique inside a company.
--
-- RADIUS is not changed by this. A device's login entry is still one per address across
-- the platform and belongs to the company that wrote it last, so a device registered with
-- two companies is online with the one that provisioned it most recently. That follows in
-- the second part of 7.5 (login entries keyed by company), after stage 7.2.
ALTER TABLE customer_devices DROP CONSTRAINT IF EXISTS uq_customer_devices_mac_address;
DROP INDEX IF EXISTS uq_customer_devices_mac;
CREATE UNIQUE INDEX IF NOT EXISTS uq_customer_devices_tenant_mac
    ON customer_devices (tenant_id, mac_address);
