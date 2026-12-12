-- Audit 14: what happened on the routers on the morning of 11 October. READ-ONLY.
-- One statement, one result, three sections.
--   ACTION    everything staff or the system did between 10:00 and 11:30 that touched a
--             router, the network, hotspot settings or packages (who, what, when)
--   LOGINS    per router and 10-minute slot since 09:00: customer sessions started and stopped.
--             A router whose "started" drops to 0 while others carry on has stopped
--             letting customers in.
--   PACKAGE   the stored validity of every hotspot package, to compare with its name
SELECT * FROM (
  SELECT 'ACTION' AS section, to_char(a.access_time, 'HH24:MI:SS') AS at_or_slot,
         a.username AS who_or_router,
         left(a.module || ' / ' || COALESCE(a.sub_module, '') || ' / ' || COALESCE(a.action, ''), 70) AS what,
         left(COALESCE(a.action_description, ''), 160) AS detail,
         NULL::bigint AS started, NULL::bigint AS stopped
  FROM (SELECT username, module, sub_module, action, action_description, access_time FROM audit_log
        UNION ALL
        SELECT username, module, sub_module, action, action_description, access_time FROM platform_audit_log) a
  WHERE a.access_time >= TIMESTAMP '2026-10-11 10:00' AND a.access_time < TIMESTAMP '2026-10-11 11:30'
    AND COALESCE(a.sub_module, '') NOT IN ('Payment Callback', 'Initiate Payment')
    AND (a.module ILIKE '%network%' OR a.module ILIKE '%router%' OR a.module ILIKE '%system%'
         OR a.module ILIKE '%package%' OR a.module ILIKE '%hotspot%' OR a.module ILIKE '%radius%'
         OR a.action_description ILIKE '%router%' OR a.action_description ILIKE '%hotspot%'
         OR a.action_description ILIKE '%reboot%' OR a.action_description ILIKE '%ADRINOLD%')
  UNION ALL
  SELECT 'LOGINS',
         to_char(date_trunc('hour', t.at) + floor(EXTRACT(MINUTE FROM t.at) / 10) * INTERVAL '10 minutes', 'HH24:MI'),
         COALESCE(nd.name, t.nas), NULL, NULL,
         count(*) FILTER (WHERE t.kind = 'start'), count(*) FILTER (WHERE t.kind = 'stop')
  FROM (SELECT acctstarttime AS at, 'start' AS kind, split_part(CAST(nasipaddress AS varchar), '/', 1) AS nas FROM radacct
         WHERE acctstarttime >= TIMESTAMP '2026-10-11 09:00'
        UNION ALL
        SELECT acctstoptime, 'stop', split_part(CAST(nasipaddress AS varchar), '/', 1) FROM radacct
         WHERE acctstoptime >= TIMESTAMP '2026-10-11 09:00') t
  LEFT JOIN network_device nd ON t.nas IN (nd.ip_address, nd.vpn_ip) AND nd.active
  GROUP BY 2, 3
  UNION ALL
  SELECT 'PACKAGE', NULL, p.company_id,
         p.package_name || '  (Ksh ' || p.price || ')',
         'validity ' || COALESCE(p.validity_value::text, '?') || ' ' || COALESCE(p.validity_type, '?')
           || CASE WHEN p.active_status THEN '' ELSE '  [inactive]' END,
         NULL, NULL
  FROM net_packages p
  WHERE upper(COALESCE(p.package_category, 'HOTSPOT')) <> 'TV'
) x
ORDER BY section, CASE WHEN section = 'LOGINS' THEN who_or_router END, at_or_slot, what;
