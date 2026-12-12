-- Payment audit 04: the individual payments behind the scorecard faults. READ-ONLY.
-- One statement, one result, newest first, at most 500 rows. Phone numbers are masked.
-- reason:
--   NOT_IN_LEDGER        M-Pesa confirmed the payment; no posting to 1110
--   HIDDEN_FROM_SCREEN   as above, and the "Money not in the books" screen does not list it
--   NO_COMPANY           cannot be booked until a company is set
--   NOT_CONNECTED        paid, not connected after 1 hour
--   STILL_PENDING        STK accepted, no outcome after 1 hour
SELECT * FROM (
  SELECT 'HOTSPOT/TV' AS service, t.id AS payment_id,
         to_char(t.datecreated, 'YYYY-MM-DD HH24:MI') AS created,
         t.company_id, left(t.status, 28) AS status, COALESCE(t.issuccessfull, false) AS paid_flag,
         COALESCE(t.amount, np.price) AS amount_kes, np.package_name,
         CASE WHEN t.mpesa_receipt = t.checkout_request_id THEN '(status query, no receipt)' ELSE t.mpesa_receipt END AS mpesa_receipt,
         CASE WHEN length(t.customer_number) >= 7
              THEN left(t.customer_number, 4) || '****' || right(t.customer_number, 3) ELSE '(short)' END AS phone,
         t.session_id,
         concat_ws(', ',
           CASE WHEN m.money AND NOT m.posted THEN 'NOT_IN_LEDGER' END,
           CASE WHEN m.money AND NOT m.posted
                 AND (NOT COALESCE(t.issuccessfull, false)
                      OR COALESCE(t.status, '') IN ('PENDING','PENDING_USER_PIN','INITIATING'))
                THEN 'HIDDEN_FROM_SCREEN' END,
           CASE WHEN m.money AND (t.company_id IS NULL OR btrim(t.company_id) = '') THEN 'NO_COMPANY' END,
           CASE WHEN t.status IN ('PAID_GL_POSTED','PAID_GL_PENDING','PAID_PROVISIONING_FAILED')
                 AND t.provisioned_at IS NULL AND t.datecreated < LOCALTIMESTAMP - INTERVAL '1 hour'
                THEN 'NOT_CONNECTED' END,
           CASE WHEN COALESCE(t.status, '') IN ('INITIATING','PENDING','PENDING_USER_PIN')
                 AND NOT COALESCE(t.issuccessfull, false) AND t.checkout_request_id IS NOT NULL
                 AND t.datecreated < LOCALTIMESTAMP - INTERVAL '1 hour'
                THEN 'STILL_PENDING' END) AS reason,
         t.datecreated AS sort_ts
  FROM trigger_payments t
  LEFT JOIN net_packages np ON np.idxno = t.package_id
  CROSS JOIN LATERAL (
    SELECT (COALESCE(t.issuccessfull, false)
            OR COALESCE(t.status, '') IN ('PAID_GL_POSTED','PAID_GL_PENDING','PAID_PROVISIONING_FAILED','PAID_TV_MAC_MISSING','COMPLETED')
            OR t.mpesa_receipt IS NOT NULL) AS money,
           EXISTS (SELECT 1 FROM account_postings ap WHERE ap.source_id = t.id AND ap.account_code = '1110') AS posted
  ) m
  UNION ALL
  SELECT 'PPPOE', p.id, to_char(p.created_at, 'YYYY-MM-DD HH24:MI'), c.code, p.status, p.status = 'COMPLETED',
         p.amount, NULL, p.mpesa_receipt,
         CASE WHEN length(p.phone_number) >= 7
              THEN left(p.phone_number, 4) || '****' || right(p.phone_number, 3) ELSE '(short)' END,
         NULL,
         concat_ws(', ',
           CASE WHEN p.status = 'COMPLETED' AND NOT EXISTS (SELECT 1 FROM account_postings ap
                     WHERE ap.source_id = p.id AND ap.account_code = '1110') THEN 'NOT_IN_LEDGER' END,
           CASE WHEN p.status = 'PENDING' AND p.created_at < LOCALTIMESTAMP - INTERVAL '1 hour' THEN 'STILL_PENDING' END),
         p.created_at
  FROM pppoe_payments p
  LEFT JOIN companies c ON c.id = p.tenant_id
) x
WHERE x.reason <> ''
ORDER BY x.sort_ts DESC
LIMIT 500;
