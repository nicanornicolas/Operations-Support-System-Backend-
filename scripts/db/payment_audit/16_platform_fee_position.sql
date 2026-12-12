-- Audit 16: where the system (platform) fee stands on production. READ-ONLY.
-- One statement, one result, four sections.
--   COMPANY     each active company: its fee terms, whether it is suspended, how many agreements
--   AGREEMENT   each investor agreement: its fee rules, routers, what was charged and paid
--   COVERAGE    each active router: whether an agreement covers it, and the hotspot income it
--               took this month and last month. Income on a router with no agreement is
--               never charged a system fee.
--   STATEMENT   month-end statements made so far, per month
SELECT * FROM (
  SELECT 'COMPANY' AS section, c.code AS company, c.name AS item,
         'fee ' || COALESCE(ts.hotspot_fee_percent::text, '?') || '% hotspot + Ksh ' || COALESCE(ts.pppoe_fee_per_customer::text, '?')
           || ' per paying PPPoE customer; due day ' || COALESCE(ts.fee_due_day::text, '?') || ', suspension day ' || COALESCE(ts.fee_suspend_day::text, '?') AS detail,
         'status ' || COALESCE(ts.status, '(none)') || COALESCE(' (' || ts.suspended_reason || ')', '') AS state,
         (SELECT count(*) FROM investor_agreements a WHERE a.tenant_id = c.id AND a.status = 'ACTIVE')::text AS n1,
         NULL::numeric AS amount_1, NULL::numeric AS amount_2
  FROM companies c LEFT JOIN tenant_settings ts ON ts.tenant_id = c.id
  WHERE c.is_active
  UNION ALL
  SELECT 'AGREEMENT', c.code, a.agreement_code || ' — ' || i.legal_name,
         COALESCE((SELECT string_agg(r.service_type || ' ' || r.calculation_basis || ' ' || r.rate_value, '; ' ORDER BY r.service_type)
                     FROM revenue_share_rules r WHERE r.agreement_id = a.id AND r.is_active), 'NO FEE RULES'),
         a.status || ' / fees ' || a.fee_status,
         (SELECT count(*) FROM router_ownership_history roh WHERE roh.agreement_id = a.id AND roh.end_date IS NULL)::text || ' router(s)',
         COALESCE((SELECT sum(e.amount) FROM platform_fee_entries e WHERE e.agreement_id = a.id AND e.amount > 0), 0),
         COALESCE((SELECT -sum(e.amount) FROM platform_fee_entries e WHERE e.agreement_id = a.id AND e.amount < 0), 0)
  FROM investor_agreements a JOIN companies c ON c.id = a.tenant_id JOIN investors i ON i.id = a.investor_id
  UNION ALL
  SELECT 'COVERAGE', nd.company_id, nd.name,
         COALESCE((SELECT a.agreement_code FROM router_ownership_history roh JOIN investor_agreements a ON a.id = roh.agreement_id
                    WHERE roh.router_id = nd.id AND roh.end_date IS NULL LIMIT 1), 'NO AGREEMENT'),
         'hotspot income: this month / last month',
         NULL,
         COALESCE((SELECT -sum(ap.amount) FROM account_postings ap WHERE ap.router_id = nd.id AND ap.amount < 0
                    AND ap.service_type IN ('HOTSPOT', 'TV') AND ap.occurred_at >= date_trunc('month', LOCALTIMESTAMP)), 0),
         COALESCE((SELECT -sum(ap.amount) FROM account_postings ap WHERE ap.router_id = nd.id AND ap.amount < 0
                    AND ap.service_type IN ('HOTSPOT', 'TV') AND ap.occurred_at >= date_trunc('month', LOCALTIMESTAMP) - INTERVAL '1 month'
                    AND ap.occurred_at < date_trunc('month', LOCALTIMESTAMP)), 0)
  FROM network_device nd WHERE nd.active
  UNION ALL
  SELECT 'STATEMENT', c.code, s.period_year_month, count(*) || ' statement(s)', string_agg(DISTINCT s.status, ', '),
         NULL, sum(s.hotspot_gross_revenue), sum(s.total_maintenance_due)
  FROM investor_billing_snapshots s JOIN companies c ON c.id = s.tenant_id
  GROUP BY c.code, s.period_year_month
) x
ORDER BY CASE section WHEN 'COMPANY' THEN 1 WHEN 'AGREEMENT' THEN 2 WHEN 'COVERAGE' THEN 3 ELSE 4 END, company, item;
