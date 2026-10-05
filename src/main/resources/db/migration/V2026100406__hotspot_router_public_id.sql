-- =============================================================================
-- V2026100406 — Tenancy R2 (Tier 5.1): a public id for every router.
--
-- The hotspot portal identifies the serving router by this id plus a signature that
-- only the platform can produce (blueprint 6.4). It replaces the RouterOS identity name
-- and the lookup by client IP, which overlap between companies. The id says nothing
-- about the router and never changes; a router moved to another company is a new
-- record (D-12) and so gets a new id.
--
-- Additive and idempotent.
-- =============================================================================

ALTER TABLE network_device ADD COLUMN IF NOT EXISTS public_id uuid;

UPDATE network_device SET public_id = gen_random_uuid() WHERE public_id IS NULL;

ALTER TABLE network_device ALTER COLUMN public_id SET DEFAULT gen_random_uuid();
ALTER TABLE network_device ALTER COLUMN public_id SET NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_network_device_public_id ON network_device (public_id);
