-- Payment audit 10: why M-Pesa prompts did not end in a payment. READ-ONLY.
-- One statement, one result, last 30 days, hotspot and TV prompts.
-- One row per answer exactly as stored (Safaricom's own words after "FAILED: ").
--   phones                distinct numbers that got this answer
--   phones_that_also_paid of those, numbers that have paid successfully at some time.
--                         High = the line works, the failure is of the moment.
--                         Low  = these numbers never work (not an M-Pesa line, SIM problem).
--   median_seconds        time from sending the prompt to this answer being recorded
--   overlapping           another prompt to the same number was sent in the 3 minutes before
--   number_switched       the same device had just tried a different number (10 minutes before)
--   other_device_online   the number already had a running package on another device
SELECT COALESCE(t.status, '(null)') AS answer,
       count(*) AS prompts,
       count(DISTINCT t.customer_number) AS phones,
       count(DISTINCT t.customer_number) FILTER (WHERE EXISTS (
           SELECT 1 FROM trigger_payments ok
            WHERE ok.customer_number = t.customer_number AND COALESCE(ok.issuccessfull, false))) AS phones_that_also_paid,
       round((percentile_cont(0.5) WITHIN GROUP (
           ORDER BY EXTRACT(EPOCH FROM (t.updated_at - t.datecreated))))::numeric) AS median_seconds,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM trigger_payments p
            WHERE p.customer_number = t.customer_number AND p.id <> t.id
              AND p.datecreated < t.datecreated AND p.datecreated > t.datecreated - INTERVAL '3 minutes')) AS overlapping,
       count(*) FILTER (WHERE t.mac_address IS NOT NULL AND EXISTS (
           SELECT 1 FROM trigger_payments p
            WHERE p.mac_address = t.mac_address AND p.customer_number <> t.customer_number
              AND p.datecreated < t.datecreated AND p.datecreated > t.datecreated - INTERVAL '10 minutes')) AS number_switched,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM hotspot_session hs
            WHERE hs.payer_phone = t.customer_number AND hs.session_status = 'ACTIVE'
              AND hs.mac_address IS DISTINCT FROM t.mac_address
              AND hs.started_at < t.datecreated AND hs.expires_at > t.datecreated)) AS other_device_online,
       to_char(max(t.datecreated), 'YYYY-MM-DD HH24:MI') AS newest
FROM trigger_payments t
WHERE t.datecreated >= LOCALTIMESTAMP - INTERVAL '30 days'
  AND NOT COALESCE(t.issuccessfull, false)
GROUP BY 1
ORDER BY prompts DESC;
