-- Pre-index the correlation keys used by the EXISTS subqueries below so the
-- backfill does not full-scan hotspot_session on every matched radcheck row
-- while the app is booting inside the Flyway transaction.
CREATE INDEX IF NOT EXISTS idx_hotspot_session_voucher_code ON hotspot_session(voucher_code);
CREATE INDEX IF NOT EXISTS idx_hotspot_session_mac_address ON hotspot_session(mac_address);

-- 1. Self-heal Cleartext-Password for MAC usernames mis-stored as voucher codes
UPDATE radcheck rc SET value = rc.username
 WHERE rc.attribute = 'Cleartext-Password'
   AND rc.username ~* '^([0-9A-F]{2}[:-]){5}[0-9A-F]{2}$'
   AND EXISTS (SELECT 1 FROM hotspot_session hs WHERE hs.voucher_code = rc.value);

-- 2. Prune stale hashes for MACs bound to sessions
DELETE FROM radcheck rc
 WHERE rc.attribute IN ('NT-Password','MD5-Password')
   AND rc.username ~* '^([0-9A-F]{2}[:-]){5}[0-9A-F]{2}$'
   AND EXISTS (SELECT 1 FROM hotspot_session hs WHERE hs.mac_address = rc.username);