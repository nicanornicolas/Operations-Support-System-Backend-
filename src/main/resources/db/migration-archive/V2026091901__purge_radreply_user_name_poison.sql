-- =============================================================================
-- V2026091901: Purge radreply User-Name poison
--
-- FreeRADIUS hotspot MAC-auth woops when an Access-Accept carries a User-Name
-- attribute that differs from the requesting username. The reply then tells
-- MikroTik to rename the authenticated client (e.g. MAC 78:F2:38:8C:D1:BC) to a
-- voucher code, which breaks session binding and accounting.
--
-- HotspotRadiusService.createHotspotUsersBatch() previously wrote exactly that:
--   radreply(username=MAC, attribute='User-Name', op='=', value=voucherCode)
-- The writer has been removed from code (2026-09-19). This migration purges the
-- rows already served and still being served by FreeRADIUS.
--
-- Safe: nothing in the codebase reads radreply User-Name, and no other service
-- ever wrote it (only Mikrotik-Rate-Limit / Session-Timeout /
-- Acct-Interim-Interval / Idle-Timeout / Tunnel-Private-Group-ID / Mikrotik-Group).
-- Idempotent.
-- =============================================================================

DELETE FROM radreply WHERE attribute = 'User-Name';