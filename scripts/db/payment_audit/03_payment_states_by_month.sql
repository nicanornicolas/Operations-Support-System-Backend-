-- Payment audit 03: every payment state, by month. READ-ONLY. One statement, one result.
-- Shows which combinations of status / paid flag / ledger / receipt exist and in which
-- months, so an odd state can be dated: before a fix, or still appearing after it.
--   receipt = REAL          an M-Pesa receipt number is stored
--   receipt = CHECKOUT_ID   success came from the STK status query; no receipt number
--   in_ledger               a posting to 1110 exists for the payment
SELECT to_char(date_trunc('month', x.ts), 'YYYY-MM') AS month,
       x.service, x.company_id, x.status, x.paid_flag, x.in_ledger, x.receipt, x.connected,
       count(*) AS payments, sum(x.amount) AS amount_kes,
       to_char(max(x.ts), 'YYYY-MM-DD HH24:MI') AS newest
FROM (
  SELECT t.datecreated AS ts, 'HOTSPOT/TV' AS service, COALESCE(t.company_id, '(none)') AS company_id,
         left(COALESCE(t.status, '(null)'), 28) AS status,
         COALESCE(t.issuccessfull, false) AS paid_flag,
         EXISTS (SELECT 1 FROM account_postings ap WHERE ap.source_id = t.id AND ap.account_code = '1110') AS in_ledger,
         CASE WHEN t.mpesa_receipt IS NULL THEN 'NONE'
              WHEN t.mpesa_receipt = t.checkout_request_id THEN 'CHECKOUT_ID' ELSE 'REAL' END AS receipt,
         CASE WHEN t.status = 'COMPLETED' OR t.provisioned_at IS NOT NULL THEN 'yes' ELSE 'no' END AS connected,
         COALESCE(t.amount, np.price) AS amount
  FROM trigger_payments t
  LEFT JOIN net_packages np ON np.idxno = t.package_id
  UNION ALL
  SELECT p.created_at, 'PPPOE', COALESCE(c.code, '(none)'), COALESCE(p.status, '(null)'),
         p.status = 'COMPLETED',
         EXISTS (SELECT 1 FROM account_postings ap WHERE ap.source_id = p.id AND ap.account_code = '1110'),
         CASE WHEN p.mpesa_receipt IS NULL THEN 'NONE'
              WHEN p.mpesa_receipt = p.checkout_request_id THEN 'CHECKOUT_ID' ELSE 'REAL' END,
         '-', p.amount
  FROM pppoe_payments p
  LEFT JOIN companies c ON c.id = p.tenant_id
) x
GROUP BY 1, 2, 3, 4, 5, 6, 7, 8
ORDER BY 1 DESC, 2, 3, payments DESC;
