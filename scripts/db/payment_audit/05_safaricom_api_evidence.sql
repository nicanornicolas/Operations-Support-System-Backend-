-- Payment audit 05: what Safaricom actually answered. READ-ONLY. One statement, one result.
-- This is the evidence for the Pull design decision.
--   ACCOUNT rows   each paybill and whether its Pull registration is recorded
--   CALL rows      every kind of answer received, per month, with the field names in the
--                  answer. No phone numbers or amounts are shown, only field names.
-- If a CALL row shows response_code other than 1001, "fields_in_transaction" lists the
-- real field names of a pulled transaction. Send me that row: it settles how the
-- parser must read them.
SELECT * FROM (
  SELECT 'ACCOUNT' AS section, c.code AS company_or_month,
         pa.account_type || ' ' || pa.short_code
           || CASE WHEN pa.is_default THEN ' default' ELSE '' END
           || CASE WHEN pa.is_active THEN '' ELSE ' INACTIVE' END AS what,
         COALESCE(pa.pull_registration_status, 'never attempted') AS response_code,
         left(COALESCE(pa.pull_registration_error, ''), 200) AS response_message,
         NULL::text AS fields_in_answer, NULL::text AS fields_in_transaction,
         NULL::bigint AS calls,
         to_char(pa.pull_registered_at, 'YYYY-MM-DD HH24:MI') AS first_seen,
         COALESCE(pa.pull_registered_by, '') AS last_seen
  FROM payment_accounts pa JOIN companies c ON c.id = pa.company_id
  UNION ALL
  SELECT 'CALL', to_char(date_trunc('month', a.created_at), 'YYYY-MM'),
         a.status_source,
         COALESCE(a.raw_payload ->> 'ResponseCode', a.raw_payload ->> 'ResultCode',
                  a.raw_payload ->> 'errorCode', '(none)'),
         left(COALESCE(a.raw_payload ->> 'ResponseMessage', a.raw_payload ->> 'ResponseDescription',
                       a.raw_payload ->> 'errorMessage', ''), 200),
         CASE WHEN jsonb_typeof(a.raw_payload) = 'object'
              THEN (SELECT string_agg(k, ', ' ORDER BY k) FROM jsonb_object_keys(a.raw_payload) k) END,
         CASE WHEN jsonb_typeof(a.raw_payload #> '{Response,0,0}') = 'object'
              THEN (SELECT string_agg(k, ', ' ORDER BY k) FROM jsonb_object_keys(a.raw_payload #> '{Response,0,0}') k)
              WHEN jsonb_typeof(a.raw_payload #> '{Response,0}') = 'object'
              THEN (SELECT string_agg(k, ', ' ORDER BY k) FROM jsonb_object_keys(a.raw_payload #> '{Response,0}') k)
              WHEN jsonb_typeof(a.raw_payload #> '{Transactions,0}') = 'object'
              THEN (SELECT string_agg(k, ', ' ORDER BY k) FROM jsonb_object_keys(a.raw_payload #> '{Transactions,0}') k)
         END,
         count(*),
         to_char(min(a.created_at), 'YYYY-MM-DD HH24:MI'),
         to_char(max(a.created_at), 'YYYY-MM-DD HH24:MI')
  FROM mpesa_transaction_status_audit a
  GROUP BY 1, 2, 3, 4, 5, 6, 7
) x
ORDER BY section, company_or_month DESC, calls DESC NULLS LAST;
