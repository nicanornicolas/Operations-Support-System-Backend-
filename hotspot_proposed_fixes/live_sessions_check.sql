-- One-off diagnostic (safe: EXPLAIN reads no rows). Delete after use.

-- 1) Live Sessions (SYSADMIN, ALL)
EXPLAIN
SELECT *
FROM (
    SELECT
        ra.username AS subscriber_code,
        COALESCE(u.full_name, c.full_name, ra.username) AS subscriber_name,
        CASE
            WHEN tvd.idxno IS NOT NULL THEN 'TV_MAB'
            WHEN pa.id IS NOT NULL THEN 'PPPoE'
            ELSE 'Hotspot'
        END AS protocol,
        ra.callingstationid AS device_mac,
        split_part(CAST(ra.framedipaddress AS varchar), '/', 1) AS assigned_ip,
        nd.name AS router_name,
        COALESCE(nd.vpn_ip, nd.ip_address) AS router_management_ip,
        CASE WHEN ra.acctoutputoctets IS NULL THEN NULL
             ELSE (COALESCE(ra.acctoutputgigawords,0)::bigint * 4294967296::bigint + COALESCE(ra.acctoutputoctets,0)::bigint) END AS download_bytes,
        CASE WHEN ra.acctinputoctets IS NULL THEN NULL
             ELSE (COALESCE(ra.acctinputgigawords,0)::bigint * 4294967296::bigint + COALESCE(ra.acctinputoctets,0)::bigint) END AS upload_bytes,
        ra.acctstarttime AS connected_at,
        'R' || ra.radacctid AS session_key,
        ps.expiry_date AS expiry_date,
        CAST(NULL AS timestamp) AS expires_at,
        CAST(NULL AS bigint) AS session_id,
        c.phone_number AS phone,
        CAST(NULL AS varchar) AS package_name,
        CAST(NULL AS varchar) AS voucher_code,
        CAST(NULL AS varchar) AS mpesa_receipt,
        CAST(NULL AS varchar) AS amount_paid,
        split_part(CAST(ra.nasipaddress AS varchar), '/', 1) AS nas_ip,
        -- Online only while the router keeps reporting: open rows that missed
        -- 3 interim updates lost their router/CPE without a Stop ("lost contact").
        (COALESCE(ra.acctupdatetime, ra.acctstarttime)
            > LOCALTIMESTAMP - MAKE_INTERVAL(secs => 3 * COALESCE(NULLIF(
                CASE WHEN COALESCE(ra.acctinterval, 0) <= 0 THEN NULL ELSE ra.acctinterval END,
                0), 300))) AS online,
        COALESCE(ra.acctupdatetime, ra.acctstarttime) AS last_seen
    FROM radacct ra
    LEFT JOIN pppoe_accounts pa ON pa.username = ra.username
    LEFT JOIN users u ON u.idxno = pa.customer_idxno
    LEFT JOIN customers c ON c.customer_id = pa.customer_id
    LEFT JOIN pppoe_subscriptions ps
           ON ps.account_id = pa.id
          AND ps.id = (
              SELECT ps2.id
              FROM pppoe_subscriptions ps2
              WHERE ps2.account_id = pa.id
                AND ps2.status = 'ACTIVE'
              ORDER BY ps2.expiry_date DESC, ps2.created_at DESC
              LIMIT 1
          )
    LEFT JOIN LATERAL (
        SELECT nd0.*
        FROM network_device nd0
        WHERE nd0.id = pa.network_device_id
           OR split_part(CAST(ra.nasipaddress AS varchar), '/', 1) = nd0.vpn_ip
           OR split_part(CAST(ra.nasipaddress AS varchar), '/', 1) = nd0.ip_address
        ORDER BY CASE WHEN nd0.id = pa.network_device_id THEN 0 ELSE 1 END, nd0.id
        LIMIT 1
    ) nd ON true
    LEFT JOIN LATERAL (
        SELECT cd.idxno, cd.package_id
        FROM customer_devices cd
        JOIN net_packages tvp
          ON tvp.idxno = cd.package_id
         AND UPPER(COALESCE(tvp.package_category, '')) = 'TV'
        WHERE LOWER(cd.mac_address) = LOWER(ra.callingstationid)
          AND UPPER(COALESCE(cd.service_type, '')) = 'TV'
        ORDER BY cd.idxno DESC
        LIMIT 1
    ) tvd ON true
    WHERE ra.acctstoptime IS NULL
      AND NOT EXISTS (
          SELECT 1 FROM hotspot_session hx
          WHERE hx.session_status = 'ACTIVE'
            AND hx.redeemed_at IS NOT NULL
            AND (hx.expires_at IS NULL OR hx.expires_at > LOCALTIMESTAMP)
            AND (hx.voucher_code = ra.username
                 OR UPPER(hx.mac_address) = UPPER(ra.username)
                 OR UPPER(hx.mac_address) = UPPER(ra.callingstationid))
      )
      AND (CAST(NULL AS varchar) IS NULL OR COALESCE(pa.company_id, nd.company_id) = CAST(NULL AS varchar))
      AND (CAST(NULL AS varchar) IS NULL OR COALESCE(CAST(pa.station_id AS varchar), nd.station_id) = CAST(NULL AS varchar))

    UNION ALL

    SELECT
        COALESCE(hs.voucher_code, hs.client_phone, CAST(hs.id AS varchar)) AS subscriber_code,
        COALESCE(c.full_name, hs.payer_phone, hs.client_phone, hs.mac_address) AS subscriber_name,
        'Hotspot' AS protocol,
        hs.mac_address AS device_mac,
        COALESCE(ra.assigned_ip, hs.ip_address) AS assigned_ip,
        nd.name AS router_name,
        COALESCE(nd.vpn_ip, nd.ip_address) AS router_management_ip,
        CASE WHEN ra.acctstarttime IS NOT NULL THEN ra.download_bytes
             WHEN hs_acct.never_reported THEN NULL
             ELSE hs.data_downloaded_bytes END AS download_bytes,
        CASE WHEN ra.acctstarttime IS NOT NULL THEN ra.upload_bytes
             WHEN hs_acct.never_reported THEN NULL
             ELSE hs.data_uploaded_bytes END AS upload_bytes,
        COALESCE(ra.acctstarttime, hs.started_at) AS connected_at,
        'H' || hs.id AS session_key,
        CAST(NULL AS date) AS expiry_date,
        hs.expires_at AS expires_at,
        hs.id AS session_id,
        COALESCE(hs.payer_phone, hs.client_phone) AS phone,
        hs.package_name AS package_name,
        hs.voucher_code AS voucher_code,
        hs.mpesa_reference AS mpesa_receipt,
        CAST(hs.amount_paid AS varchar) AS amount_paid,
        ra.nas_ip AS nas_ip,
        -- No open accounting row -> last_seen NULL -> "paid, not connected";
        -- an open row the router stopped reporting -> "lost contact".
        COALESCE(ra.last_seen > LOCALTIMESTAMP - MAKE_INTERVAL(secs => 3 * ra.interval_secs), FALSE) AS online,
        ra.last_seen AS last_seen
    FROM hotspot_session hs
    LEFT JOIN network_device nd ON nd.id = hs.device_id
    LEFT JOIN LATERAL (
        SELECT r.acctstarttime,
               COALESCE(r.acctupdatetime, r.acctstarttime) AS last_seen,
               CASE WHEN COALESCE(r.acctinterval, 0) <= 0 THEN 300 ELSE r.acctinterval END AS interval_secs,
               split_part(CAST(r.framedipaddress AS varchar), '/', 1) AS assigned_ip,
               split_part(CAST(r.nasipaddress AS varchar), '/', 1) AS nas_ip,
               CASE WHEN r.acctoutputoctets IS NULL THEN NULL ELSE (COALESCE(r.acctoutputgigawords,0)::bigint * 4294967296::bigint + COALESCE(r.acctoutputoctets,0)::bigint) END AS download_bytes,
               CASE WHEN r.acctinputoctets IS NULL THEN NULL ELSE (COALESCE(r.acctinputgigawords,0)::bigint * 4294967296::bigint + COALESCE(r.acctinputoctets,0)::bigint) END AS upload_bytes
        FROM radacct r
        WHERE r.acctstoptime IS NULL
          AND (r.username = hs.voucher_code
               OR UPPER(r.username) = UPPER(hs.mac_address)
               OR UPPER(r.callingstationid) = UPPER(hs.mac_address))
        ORDER BY COALESCE(r.acctupdatetime, r.acctstarttime) DESC
        LIMIT 1
    ) ra ON TRUE
    CROSS JOIN LATERAL (
        SELECT COALESCE(hs.data_downloaded_bytes, 0) = 0
               AND COALESCE(hs.data_uploaded_bytes, 0) = 0
               -- Two equality probes (each can use a radacct username index) instead of an
               -- OR over UPPER(username). HotspotRadiusService writes MAC usernames upper-case.
               AND NOT EXISTS (SELECT 1 FROM radacct ra_hs WHERE ra_hs.username = hs.voucher_code)
               AND NOT EXISTS (SELECT 1 FROM radacct ra_hm WHERE ra_hm.username = UPPER(hs.mac_address))
               AS never_reported
    ) hs_acct
    -- Same-company customer only. Customers store 07XXXXXXXX, payments
    -- 2547XXXXXXXX, so phones are matched on their last 9 digits.
    LEFT JOIN LATERAL (
        SELECT c0.full_name
        FROM customers c0
        WHERE RIGHT(REGEXP_REPLACE(c0.phone_number, '[^0-9]', '', 'g'), 9)
              = RIGHT(REGEXP_REPLACE(COALESCE(hs.payer_phone, hs.client_phone), '[^0-9]', '', 'g'), 9)
          AND c0.company_id IS NOT DISTINCT FROM hs.company_id
        ORDER BY c0.full_name
        LIMIT 1
    ) c ON true
    WHERE hs.session_status = 'ACTIVE'
      AND hs.redeemed_at IS NOT NULL
      AND (hs.expires_at IS NULL OR hs.expires_at > LOCALTIMESTAMP)
      AND (CAST(NULL AS varchar) IS NULL OR COALESCE(hs.company_id, nd.company_id) = CAST(NULL AS varchar))
      AND (CAST(NULL AS varchar) IS NULL OR COALESCE(hs.station_id, nd.station_id) = CAST(NULL AS varchar))
) live
ORDER BY online DESC, connected_at DESC NULLS LAST, session_key ASC LIMIT 50;

-- 2) IP Mappings (SYSADMIN, ALL)
EXPLAIN
SELECT
    split_part(CAST(ra.framedipaddress AS varchar), '/', 1) AS ip,
    ra.callingstationid AS mac,
    ra.username,
    CASE WHEN pa.id IS NOT NULL THEN 'PPPOE'
         WHEN hs.id IS NOT NULL THEN 'HOTSPOT'
         ELSE COALESCE(ra.servicetype, 'UNKNOWN') END AS service,
    COALESCE(nd.site, ra.calledstationid) AS station,
    nd.name AS router_name,
    COALESCE(ra.acctstoptime, ra.acctupdatetime, ra.acctstarttime) AS last_seen,
    -- ONLINE: router still reporting. LOST: open but missed 3 interim updates —
    -- router/CPE went down without sending a Stop. EXPIRED: ended.
     CASE WHEN ra.acctstoptime IS NOT NULL THEN 'EXPIRED'
          WHEN COALESCE(ra.acctupdatetime, ra.acctstarttime)
               > LOCALTIMESTAMP - MAKE_INTERVAL(secs => 3 * COALESCE(NULLIF(
                   CASE WHEN COALESCE(ra.acctinterval, 0) <= 0 THEN NULL ELSE ra.acctinterval END,
                   0), 300)) THEN 'ONLINE'
          ELSE 'LOST' END AS status,
    split_part(CAST(ra.nasipaddress AS varchar), '/', 1) AS nas_ip,
    COALESCE(hs.payer_phone, hs.client_phone, c.phone_number) AS phone,
    c.full_name AS subscriber_name,
    hs.voucher_code, hs.mpesa_reference, hs.package_name, hs.expires_at, hs.id AS session_id,
    COALESCE(hs.company_id, pa.company_id, nd.company_id) AS company_id,
    (COALESCE(ra.acctinputgigawords,0)::bigint * 4294967296::bigint + COALESCE(ra.acctinputoctets,0)::bigint) AS bytes_in,
    (COALESCE(ra.acctoutputgigawords,0)::bigint * 4294967296::bigint + COALESCE(ra.acctoutputoctets,0)::bigint) AS bytes_out
            FROM radacct ra
LEFT JOIN LATERAL (
    SELECT hs.id, hs.voucher_code, hs.payer_phone, hs.client_phone, hs.mpesa_reference,
           hs.package_name, hs.expires_at, hs.company_id
    FROM hotspot_session hs
    WHERE hs.voucher_code = ra.username
       OR UPPER(hs.mac_address) = UPPER(ra.username)
       OR UPPER(hs.mac_address) = UPPER(ra.callingstationid)
    ORDER BY CASE WHEN hs.voucher_code = ra.username THEN 0 ELSE 1 END,
             CASE WHEN hs.started_at <= ra.acctstarttime THEN 0 ELSE 1 END,
             hs.started_at DESC NULLS LAST
    LIMIT 1
) hs ON TRUE
LEFT JOIN pppoe_accounts pa ON pa.username = ra.username
LEFT JOIN customers c ON c.customer_id = pa.customer_id
LEFT JOIN LATERAL (
    SELECT nd.name, nd.site, nd.company_id
    FROM network_device nd
    WHERE nd.ip_address = split_part(CAST(ra.nasipaddress AS varchar), '/', 1) OR nd.vpn_ip = split_part(CAST(ra.nasipaddress AS varchar), '/', 1)
    ORDER BY nd.active DESC, nd.id DESC
    LIMIT 1
) nd ON TRUE
WHERE ra.framedipaddress IS NOT NULL
  AND (NULL::text IS NULL OR split_part(CAST(ra.framedipaddress AS varchar), '/', 1) LIKE NULL::text)
  AND (NULL::text IS NULL OR COALESCE(hs.company_id, pa.company_id, nd.company_id) = NULL::text)
ORDER BY ra.acctstoptime IS NULL DESC LIMIT 50;
