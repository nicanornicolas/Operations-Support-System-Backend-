-- Payment audit 01: preflight. READ-ONLY. Run this first.
-- One statement, one result. Tells you whether the other scripts can be trusted:
--   * ROLE rows: account_postings has row level security. If "sees all rows" says NO,
--     every "not in the books" figure in the other scripts would be wrong (the ledger
--     would look empty). Log in as the database owner / a superuser and run again.
--   * COLUMN rows: every column the other scripts read. MISSING means that script
--     will fail on this server; tell me which one before running the rest.
--   * TABLE rows: row counts and the newest record, so you can see the data is live.
SELECT * FROM (
  SELECT 1 AS ord, 'ROLE' AS section, 'logged in as' AS item, current_user::text AS value
  UNION ALL
  SELECT 2, 'ROLE', 'sees all rows (superuser or bypasses row security)',
         CASE WHEN r.rolsuper OR r.rolbypassrls THEN 'YES' ELSE 'NO - results below are not reliable' END
  FROM pg_roles r WHERE r.rolname = current_user
  UNION ALL
  SELECT 3, 'ROLE', 'database / server time (payments are stored in Nairobi time)',
         current_database() || ' / ' || to_char(LOCALTIMESTAMP, 'YYYY-MM-DD HH24:MI')
  UNION ALL
  SELECT 10, 'COLUMN', need.t || '.' || need.c,
         CASE WHEN c.column_name IS NULL THEN 'MISSING' ELSE 'present' END
  FROM (VALUES
          ('trigger_payments','provisioned_at'), ('trigger_payments','settled_at'),
          ('trigger_payments','transaction_reference'), ('trigger_payments','session_id'),
          ('trigger_payments','tenant_id'), ('pppoe_payments','checkout_request_id'),
          ('pppoe_payments','payment_channel'), ('pppoe_payments','tenant_id'),
          ('payment_accounts','pull_registration_status'),
          ('mpesa_reconciliation_entry','company_id'),
          ('mpesa_transaction_status_audit','raw_payload'),
          ('orphaned_mpesa_callbacks','mpesa_receipt'), ('orphaned_mpesa_callbacks','match_state'),
          ('account_postings','occurred_at'), ('hotspot_session','payment_id')
       ) AS need(t, c)
  LEFT JOIN information_schema.columns c
         ON c.table_schema = 'public' AND c.table_name = need.t AND c.column_name = need.c
  UNION ALL SELECT 20, 'TABLE', 'trigger_payments (hotspot and TV payments)',
         count(*) || ' rows, newest ' || COALESCE(to_char(max(datecreated), 'YYYY-MM-DD HH24:MI'), '-') FROM trigger_payments
  UNION ALL SELECT 21, 'TABLE', 'pppoe_payments',
         count(*) || ' rows, newest ' || COALESCE(to_char(max(created_at), 'YYYY-MM-DD HH24:MI'), '-') FROM pppoe_payments
  UNION ALL SELECT 22, 'TABLE', 'account_postings on 1110 (M-Pesa clearing)',
         count(*) || ' rows, newest ' || COALESCE(to_char(max(occurred_at), 'YYYY-MM-DD HH24:MI'), '-') FROM account_postings WHERE account_code = '1110'
  UNION ALL SELECT 23, 'TABLE', 'mpesa_transaction_status_audit (calls made to Safaricom)',
         count(*) || ' rows, newest ' || COALESCE(to_char(max(created_at), 'YYYY-MM-DD HH24:MI'), '-') FROM mpesa_transaction_status_audit
  UNION ALL SELECT 24, 'TABLE', 'mpesa_reconciliation_entry (daily cross-check results)',
         count(*) || ' rows, newest day ' || COALESCE(max(reconciliation_date)::text, '-') FROM mpesa_reconciliation_entry
  UNION ALL SELECT 25, 'TABLE', 'orphaned_mpesa_callbacks',
         count(*) || ' rows, newest ' || COALESCE(to_char(max(received_at), 'YYYY-MM-DD HH24:MI'), '-') FROM orphaned_mpesa_callbacks
) x
ORDER BY ord, item;
