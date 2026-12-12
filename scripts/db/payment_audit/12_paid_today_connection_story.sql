-- Audit 12: what happened to each customer who paid in the last 12 hours. READ-ONLY.
-- One statement, one result, newest payment first, at most 80 rows. Phones are masked.
--   package_left       time left on the package right now (negative = already ended)
--   session_status     ACTIVE = counted on Live Sessions; DISCONNECTED = the router reported
--                      a stop, so the customer is dropped from Live Sessions even though
--                      the package is still valid
--   connections        how many times the router reported this customer starting a session
--   online_now         the router is still reporting an open session
--   minutes_online     total time the router reported them connected
--   last_stop_reason   why the router ended the last session:
--                        Idle-Timeout / Lost-Carrier / Lost-Service = the device went quiet or left
--                        Session-Timeout = the package time ran out
--                        Admin-Reset / NAS-Request = something told the router to disconnect them
--                        User-Request = the customer logged out
--   rejected_logins    times the router asked to let them back in after paying and was refused
SELECT to_char(tp.datecreated, 'MM-DD HH24:MI') AS paid_at,
       left(tp.customer_number, 4) || '****' || right(tp.customer_number, 3) AS phone,
       nd.name AS router,
       hs.package_name,
       to_char(hs.expires_at - LOCALTIMESTAMP, 'HH24"h"MI"m"') AS package_left,
       hs.session_status,
       a.connections,
       a.online_now,
       a.minutes_online,
       to_char(a.last_start, 'HH24:MI') AS last_start,
       to_char(a.last_stop, 'HH24:MI') AS last_stop,
       a.last_stop_reason,
       (SELECT count(*) FROM radpostauth pa
         WHERE pa.authdate >= tp.datecreated AND pa.reply = 'Access-Reject'
           AND (pa.username = hs.voucher_code OR upper(pa.username) = upper(hs.mac_address))) AS rejected_logins
FROM trigger_payments tp
JOIN hotspot_session hs ON hs.id = tp.session_id
LEFT JOIN network_device nd ON nd.id = hs.device_id
LEFT JOIN LATERAL (
    SELECT count(*) AS connections,
           bool_or(r.acctstoptime IS NULL) AS online_now,
           round(sum(EXTRACT(EPOCH FROM (COALESCE(r.acctstoptime, r.acctupdatetime, r.acctstarttime) - r.acctstarttime))) / 60) AS minutes_online,
           max(r.acctstarttime) AS last_start,
           max(r.acctstoptime) AS last_stop,
           (array_agg(r.acctterminatecause ORDER BY r.acctstoptime DESC NULLS LAST)
              FILTER (WHERE r.acctstoptime IS NOT NULL))[1] AS last_stop_reason
    FROM radacct r
    WHERE r.acctstarttime >= tp.datecreated - INTERVAL '2 minutes'
      AND (r.username = hs.voucher_code
           OR upper(r.username) = upper(hs.mac_address)
           OR upper(r.callingstationid) = upper(hs.mac_address))
) a ON TRUE
WHERE COALESCE(tp.issuccessfull, false)
  AND tp.datecreated >= LOCALTIMESTAMP - INTERVAL '12 hours'
ORDER BY tp.datecreated DESC
LIMIT 80;
