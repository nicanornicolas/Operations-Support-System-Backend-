-- Payment audit 02: scorecard. READ-ONLY. One statement, one result.
-- One row per concern from the payment review. For each concern it shows how many
-- records match in total, in the last 30 days and in the last 7 days, and when the
-- newest one happened.
--
-- How to read "live vs done":
--   total > 0, last_7_days = 0, newest is old  -> the fault is fixed; old records remain to clean up
--   last_7_days > 0                            -> still happening on the deployed code
--   total = 0                                  -> never happened here
-- Rows marked CONTEXT are not faults; they answer a design question (see how_to_read).
WITH tp AS (
  SELECT t.id, t.datecreated AS ts, t.status, t.company_id, t.mpesa_receipt, t.checkout_request_id,
         t.transaction_reference, t.provisioned_at,
         COALESCE(t.issuccessfull, false) AS flag_paid,
         COALESCE(t.status, '') IN ('PAID_GL_POSTED','PAID_GL_PENDING','PAID_PROVISIONING_FAILED',
                                    'PAID_TV_MAC_MISSING','COMPLETED') AS paid_status,
         (t.mpesa_receipt IS NOT NULL AND t.mpesa_receipt = t.checkout_request_id) AS receipt_is_checkout,
         EXISTS (SELECT 1 FROM account_postings ap
                 WHERE ap.source_id = t.id AND ap.account_code = '1110') AS posted
  FROM trigger_payments t
),
tpm AS (  -- hotspot/TV payments with any evidence that M-Pesa took the money
  SELECT * FROM tp WHERE flag_paid OR paid_status OR mpesa_receipt IS NOT NULL
),
pp AS (
  SELECT p.id, p.created_at AS ts, p.status, p.mpesa_receipt, p.checkout_request_id,
         EXISTS (SELECT 1 FROM account_postings ap
                 WHERE ap.source_id = p.id AND ap.account_code = '1110') AS posted
  FROM pppoe_payments p
),
findings AS (
  SELECT 'H01' AS check_id, ts FROM tpm WHERE NOT posted
  UNION ALL
  SELECT 'H02', ts FROM tpm WHERE NOT posted
         AND (NOT flag_paid OR COALESCE(status, '') IN ('PENDING','PENDING_USER_PIN','INITIATING'))
  UNION ALL SELECT 'H03', ts FROM tp  WHERE paid_status AND NOT flag_paid
  UNION ALL SELECT 'H04', ts FROM tp  WHERE posted AND NOT (flag_paid AND paid_status)
  UNION ALL SELECT 'H05', ts FROM tpm WHERE company_id IS NULL OR btrim(company_id) = ''
  UNION ALL SELECT 'H06', ts FROM tpm WHERE receipt_is_checkout
  UNION ALL SELECT 'H07', ts FROM tp
         WHERE status IN ('PAID_GL_POSTED','PAID_GL_PENDING','PAID_PROVISIONING_FAILED')
           AND provisioned_at IS NULL AND ts < LOCALTIMESTAMP - INTERVAL '1 hour'
  UNION ALL SELECT 'H08', ts FROM tp
         WHERE COALESCE(status, '') IN ('INITIATING','PENDING','PENDING_USER_PIN') AND NOT flag_paid
           AND checkout_request_id IS NOT NULL AND ts < LOCALTIMESTAMP - INTERVAL '1 hour'
  UNION ALL SELECT 'H09', ts FROM tpm WHERE transaction_reference IS NULL OR btrim(transaction_reference) = ''
  UNION ALL SELECT 'H10', ts FROM tpm
  UNION ALL SELECT 'P01', ts FROM pp WHERE status = 'PENDING' AND ts < LOCALTIMESTAMP - INTERVAL '1 hour'
  UNION ALL SELECT 'P02', ts FROM pp WHERE status = 'COMPLETED' AND NOT posted
  UNION ALL SELECT 'P03', ts FROM pp WHERE status = 'COMPLETED' AND (mpesa_receipt IS NULL OR btrim(mpesa_receipt) = '')
  UNION ALL SELECT 'P04', ts FROM pp WHERE status = 'COMPLETED'
  UNION ALL SELECT 'P05', ts FROM pp
  UNION ALL
  SELECT 'L01', max(occurred_at) FROM account_postings ap
   WHERE EXISTS (SELECT 1 FROM account_postings a1
                 WHERE a1.source_id = ap.source_id AND a1.source_type = ap.source_type AND a1.account_code = '1110')
   GROUP BY ap.source_type, ap.source_id HAVING sum(ap.amount) <> 0
  UNION ALL
  SELECT 'L02', ap.occurred_at FROM account_postings ap
   WHERE ap.account_code = '1110' AND ap.source_type LIKE 'MPESA%'
     AND NOT EXISTS (SELECT 1 FROM trigger_payments t WHERE t.id = ap.source_id)
     AND NOT EXISTS (SELECT 1 FROM pppoe_payments p WHERE p.id = ap.source_id)
  UNION ALL
  SELECT 'L03', max(ts) FROM (
      SELECT mpesa_receipt AS receipt, ts FROM tp WHERE mpesa_receipt IS NOT NULL AND NOT receipt_is_checkout
      UNION ALL
      SELECT mpesa_receipt, ts FROM pp WHERE mpesa_receipt IS NOT NULL
  ) r GROUP BY receipt HAVING count(*) > 1
  UNION ALL
  SELECT 'L04', max(occurred_at) FROM account_postings
   WHERE account_code = '1110' GROUP BY source_type, source_id HAVING count(*) > 1
  UNION ALL SELECT 'O01', received_at FROM orphaned_mpesa_callbacks WHERE result_code = 0
  UNION ALL SELECT 'O02', received_at FROM orphaned_mpesa_callbacks WHERE result_code IS DISTINCT FROM 0
  UNION ALL SELECT 'E01', created_at  FROM payment_intents
  UNION ALL SELECT 'E02', received_at FROM payment_gateway_events
  UNION ALL SELECT 'E03', created_at  FROM service_orders
  UNION ALL SELECT 'S01', created_at  FROM mpesa_transaction_status_audit WHERE status_source = 'PULL_TRANSACTIONS'
  UNION ALL SELECT 'S02', created_at  FROM mpesa_transaction_status_audit
         WHERE status_source = 'PULL_TRANSACTIONS'
           AND COALESCE(raw_payload ->> 'ResponseCode', '') NOT IN ('1001', '')
  UNION ALL SELECT 'S03', created_at  FROM mpesa_transaction_status_audit WHERE status_source = 'QUERY_STATUS'
  UNION ALL SELECT 'R01', reconciliation_date::timestamp FROM mpesa_reconciliation_entry
         WHERE outcome = 'UNMATCHED_IN_DARAJA' AND NOT COALESCE(resolved, false)
  UNION ALL SELECT 'R02', reconciliation_date::timestamp FROM mpesa_reconciliation_entry WHERE outcome = 'UNMATCHED_IN_IBS'
  UNION ALL SELECT 'R03', reconciliation_date::timestamp FROM mpesa_reconciliation_entry WHERE outcome IN ('MATCHED','AUTO_HEALED')
),
checks(check_id, concern, how_to_read) AS (VALUES
  ('H01','Hotspot/TV: M-Pesa confirmed, revenue not in the ledger','Fault. Each one is money received and not booked. Detail: script 04.'),
  ('H02','Hotspot/TV: of H01, not shown on the "Money not in the books" screen','Fault in the screen. If total > 0 the screen query needs widening.'),
  ('H03','Hotspot/TV: status says paid but the paid flag is off','Fault. Recent rows mean the deployed code still writes this state.'),
  ('H04','Hotspot/TV: in the ledger but not marked paid','Old /trigger-payment path. Expect none in the last 7 days.'),
  ('H05','Hotspot/TV: M-Pesa confirmed, no company on the payment','Fault. Cannot be booked until a company is set.'),
  ('H06','Hotspot/TV: confirmed by status query, no real M-Pesa receipt stored','Design gap. These can never be matched to a Safaricom statement by receipt.'),
  ('H07','Hotspot/TV: paid, still not connected after 1 hour','Fault if recent. Customers to compensate. Detail: script 04.'),
  ('H08','Hotspot/TV: STK accepted, still pending after 1 hour','Outcome unknown. Recent rows mean STK recovery is not closing them.'),
  ('H09','Hotspot/TV: M-Pesa confirmed, no unique payment reference','CONTEXT. Shows how many payments could not be joined to a paybill confirmation by reference.'),
  ('H10','Hotspot/TV: all payments with M-Pesa confirmation','CONTEXT. The base that H01-H09 are counted against.'),
  ('P01','PPPoE: payment still pending after 1 hour','Fault if recent. PPPoE has no recovery when a callback is lost.'),
  ('P02','PPPoE: completed, revenue not in the ledger','Fault.'),
  ('P03','PPPoE: completed with no M-Pesa receipt','Fault.'),
  ('P04','PPPoE: completed payments','CONTEXT. Zero means the PPPoE M-Pesa path has never completed a payment.'),
  ('P05','PPPoE: all payment attempts','CONTEXT.'),
  ('L01','Ledger: M-Pesa entry whose debit and credit do not cancel','Fault. Must be 0.'),
  ('L02','Ledger: M-Pesa posting with no payment record behind it','Fault. Must be 0.'),
  ('L03','Same M-Pesa receipt on more than one payment','Fault. Must be 0.'),
  ('L04','Ledger: payment posted to 1110 more than once','Fault. Must be 0.'),
  ('O01','M-Pesa success callback that matched no payment','Money received with no record of who paid. Detail: script 07.'),
  ('O02','M-Pesa failure callback that matched no payment','Low concern; shows callbacks arriving for unknown requests.'),
  ('E01','payment_intents rows','CONTEXT. Zero means the PaymentIntent model is not used by any live flow.'),
  ('E02','payment_gateway_events rows','CONTEXT. Same question as E01.'),
  ('E03','service_orders rows','CONTEXT. Same question as E01 (TV may create some).'),
  ('S01','Safaricom Pull: calls made','CONTEXT. Shows the hourly job is running.'),
  ('S02','Safaricom Pull: calls that returned something other than "no records"','CONTEXT. Zero means Pull has never delivered a transaction. Detail: script 05.'),
  ('S03','Safaricom TransactionStatus: calls recorded','CONTEXT. Zero means that lookup has never succeeded.'),
  ('R01','Daily cross-check: in IBS, not in Safaricom, unresolved','Noise while Pull returns nothing; real once it works.'),
  ('R02','Daily cross-check: in Safaricom, not in IBS','Only possible once Pull returns data.'),
  ('R03','Daily cross-check: matched or auto-healed','Only possible once Pull returns data.')
)
SELECT c.check_id, c.concern,
       count(f.check_id)                                                          AS total,
       count(*) FILTER (WHERE f.ts >= LOCALTIMESTAMP - INTERVAL '30 days')        AS last_30_days,
       count(*) FILTER (WHERE f.ts >= LOCALTIMESTAMP - INTERVAL '7 days')         AS last_7_days,
       to_char(max(f.ts), 'YYYY-MM-DD HH24:MI')                                   AS newest,
       c.how_to_read
FROM checks c
LEFT JOIN findings f ON f.check_id = c.check_id
GROUP BY c.check_id, c.concern, c.how_to_read
ORDER BY c.check_id;
