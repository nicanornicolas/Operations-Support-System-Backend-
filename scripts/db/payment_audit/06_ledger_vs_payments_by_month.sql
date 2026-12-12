-- Payment audit 06: control totals. READ-ONLY. One statement, one result.
-- Per month and company: money M-Pesa confirmed according to the payment tables, against
-- money posted to 1110 (M-Pesa clearing) in the ledger. difference_kes should be 0.
-- A non-zero difference is money confirmed and not booked (positive) or booked with no
-- confirmed payment behind it (negative). Compare confirmed_kes with the paybill
-- statement for the same month to see what never reached IBS at all.
WITH confirmed AS (
  SELECT date_trunc('month', t.datecreated) AS m, COALESCE(t.company_id, '(none)') AS company,
         count(*) AS n, sum(COALESCE(t.amount, np.price)) AS kes
  FROM trigger_payments t LEFT JOIN net_packages np ON np.idxno = t.package_id
  WHERE COALESCE(t.issuccessfull, false)
     OR COALESCE(t.status, '') IN ('PAID_GL_POSTED','PAID_GL_PENDING','PAID_PROVISIONING_FAILED','PAID_TV_MAC_MISSING','COMPLETED')
     OR t.mpesa_receipt IS NOT NULL
  GROUP BY 1, 2
  UNION ALL
  SELECT date_trunc('month', p.created_at), COALESCE(c.code, '(none)'), count(*), sum(p.amount)
  FROM pppoe_payments p LEFT JOIN companies c ON c.id = p.tenant_id
  WHERE p.status = 'COMPLETED'
  GROUP BY 1, 2
),
conf AS (SELECT m, company, sum(n) AS n, sum(kes) AS kes FROM confirmed GROUP BY 1, 2),
ledger AS (
  SELECT date_trunc('month', ap.occurred_at) AS m, COALESCE(ap.company_id, '(none)') AS company,
         count(*) AS n, sum(ap.amount) AS kes,
         string_agg(DISTINCT ap.source_type, ', ' ORDER BY ap.source_type) AS source_types
  FROM account_postings ap
  WHERE ap.account_code = '1110' AND ap.source_type LIKE 'MPESA%'
  GROUP BY 1, 2
)
SELECT to_char(COALESCE(conf.m, ledger.m), 'YYYY-MM') AS month,
       COALESCE(conf.company, ledger.company)         AS company,
       COALESCE(conf.n, 0)     AS confirmed_payments,
       COALESCE(conf.kes, 0)   AS confirmed_kes,
       COALESCE(ledger.n, 0)   AS ledger_postings,
       COALESCE(ledger.kes, 0) AS ledger_kes,
       COALESCE(conf.kes, 0) - COALESCE(ledger.kes, 0) AS difference_kes,
       ledger.source_types
FROM conf FULL JOIN ledger ON ledger.m = conf.m AND ledger.company = conf.company
ORDER BY 1 DESC, 2;
