-- trigger_payments.station_id is BIGINT (V53, mirrors the ledger's numeric
-- dimension), but operational station ids are codes such as 'STATION-001'
-- (hotspot_session, network_device, users). parseLongOrNull() therefore always
-- stored NULL. Carry the code verbatim in station_code; station_id stays for
-- the numeric ledger dimension until the tenant/station key cutover.

ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS station_code VARCHAR(50);

UPDATE trigger_payments tp
SET station_code = hs.station_id
FROM hotspot_session hs
WHERE hs.id = tp.session_id
  AND tp.station_code IS NULL
  AND hs.station_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_trigger_payments_station_code ON trigger_payments(station_code);
