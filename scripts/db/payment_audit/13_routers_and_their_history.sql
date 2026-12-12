-- Audit 13: every router record, whether it is still in use, and the history tied to it. READ-ONLY.
-- One statement, one result. Use it to decide which records to retire.
--   router_active / node_status    what the router register says
--   device / device_active         the linked hotspot device record, if there is one
--   open_outage_since              an outage still open for it (this is what the red banner reads)
--   last_answered                  last health check that got an answer
--   sessions / payments / revenue  history that must be kept when it is retired
SELECT r.idxno AS router_no, r.name AS router, r.company_id AS company,
       r.status AS router_active, r.node_status, r.authentication_status AS login_status,
       COALESCE(r.vpn_ip, r.ip_address) AS address,
       d.id AS device_no, d.name AS device, d.active AS device_active,
       to_char(o.started_at, 'YYYY-MM-DD HH24:MI') AS open_outage_since,
       (SELECT to_char(max(h.created_at), 'YYYY-MM-DD HH24:MI') FROM router_health_snapshots h
         WHERE h.router_id = r.idxno AND h.reachable) AS last_answered,
       (SELECT count(*) FROM hotspot_session hs WHERE hs.device_id = d.id) AS sessions,
       (SELECT count(*) FROM trigger_payments tp WHERE tp.router_id = d.id AND COALESCE(tp.issuccessfull, false)) AS payments,
       (SELECT COALESCE(sum(ap.amount), 0) FROM account_postings ap WHERE ap.router_id = d.id AND ap.account_code = '1110') AS revenue_kes,
       (SELECT to_char(max(tp.datecreated), 'YYYY-MM-DD') FROM trigger_payments tp
         WHERE tp.router_id = d.id AND COALESCE(tp.issuccessfull, false)) AS last_payment
FROM network_routers r
LEFT JOIN network_device d ON d.router_id = r.idxno
LEFT JOIN LATERAL (
    SELECT min(o.started_at) AS started_at FROM network_outages o
     WHERE o.router_idxno = r.idxno AND o.status = 'IN_PROGRESS'
) o ON TRUE
ORDER BY (o.started_at IS NOT NULL) DESC, r.status DESC, r.company_id, r.name;
