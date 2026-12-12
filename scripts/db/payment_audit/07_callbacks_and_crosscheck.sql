-- Payment audit 07: unmatched callbacks and the daily cross-check. READ-ONLY.
-- One statement, one result.
--   CALLBACK rows     M-Pesa callbacks that matched no payment in IBS, per month and result.
--                     result 0 = Safaricom says the customer was charged.
--   CROSSCHECK rows   outcomes of the daily Safaricom cross-check, per month and company.
SELECT * FROM (
  SELECT 'CALLBACK' AS section, to_char(date_trunc('month', o.received_at), 'YYYY-MM') AS month,
         '(no company: matched no payment)' AS company,
         'result ' || COALESCE(o.result_code::text, '?') || ' ' || left(COALESCE(o.result_desc, ''), 60) AS outcome,
         COALESCE(o.match_state, '(none)') AS state,
         count(*) AS records, sum(o.amount) AS amount_kes,
         count(*) FILTER (WHERE o.mpesa_receipt IS NOT NULL) AS with_receipt,
         to_char(max(o.received_at), 'YYYY-MM-DD HH24:MI') AS newest
  FROM orphaned_mpesa_callbacks o
  GROUP BY 1, 2, 3, 4, 5
  UNION ALL
  SELECT 'CROSSCHECK', to_char(date_trunc('month', e.reconciliation_date), 'YYYY-MM'),
         COALESCE(e.company_id, '(none)'), e.outcome,
         CASE WHEN COALESCE(e.resolved, false) THEN 'resolved' ELSE 'open' END,
         count(*), sum(e.amount),
         count(*) FILTER (WHERE e.safaricom_exists),
         max(e.reconciliation_date)::text
  FROM mpesa_reconciliation_entry e
  GROUP BY 1, 2, 3, 4, 5
) x
ORDER BY section, month DESC, records DESC;
