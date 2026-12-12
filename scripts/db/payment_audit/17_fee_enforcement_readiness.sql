-- 17: Is it safe to switch system fee enforcement on?  READ-ONLY, one statement.
-- Run AFTER the platform fee release is live (it reads columns that release adds).
-- One row per agreement that has ever been charged, plus one first row for the setup.
--   would_block_today = 'YES' means: with enforcement on, sales stop on those routers right now.
--   Switch enforcement on only when every would_block_today is 'no' or is a block you intend.
WITH receiving AS (
    SELECT pa.account_type || ' ' || pa.short_code || ' (' || c.name || ')' AS account
      FROM platform_settings s
      JOIN payment_accounts pa ON pa.id::text = s.value AND pa.is_active
      JOIN companies c ON c.id = pa.company_id
     WHERE s.key = 'fees.receiving-account-id'
), per_agreement AS (
    SELECT a.id, a.agreement_code, a.kind, a.status, a.fee_status, a.tenant_id, a.investor_id,
           COALESCE(SUM(e.amount), 0) AS balance,
           MIN(e.due_date) FILTER (WHERE e.entry_type = 'CHARGE') AS first_due,
           MAX(e.suspend_date) FILTER (WHERE e.entry_type = 'CHARGE') AS latest_suspend_date
      FROM investor_agreements a
      LEFT JOIN platform_fee_entries e ON e.agreement_id = a.id
     GROUP BY a.id, a.agreement_code, a.kind, a.status, a.fee_status, a.tenant_id, a.investor_id
)
SELECT 0 AS ord,
       'SETUP' AS company,
       'receiving account: ' || COALESCE((SELECT account FROM receiving), 'NOT CHOSEN - nobody can pay by prompt') AS agreement,
       'platform company: ' || COALESCE((SELECT code FROM companies WHERE entity_type = 'PLATFORM_ENTITY'), 'MISSING') AS paid_by,
       NULL::numeric AS balance_kes, NULL::date AS first_due, NULL::date AS latest_suspend_date,
       'companies without own agreement: ' || (SELECT count(*) FROM companies c
            WHERE c.entity_type = 'ISP_TENANT'
              AND NOT EXISTS (SELECT 1 FROM investor_agreements a WHERE a.tenant_id = c.id AND a.kind = 'COMPANY' AND a.status = 'ACTIVE')) AS standing,
       NULL AS would_block_today,
       NULL AS reminder_phone_on_record
UNION ALL
SELECT 1, c.name, p.agreement_code || ' (' || p.status || ')',
       CASE WHEN p.kind = 'COMPANY' THEN 'the company admin' ELSE 'investor ' || i.legal_name END,
       p.balance, p.first_due, p.latest_suspend_date, p.fee_status,
       CASE WHEN p.fee_status = 'SUSPENDED' AND p.status = 'ACTIVE' THEN 'YES' ELSE 'no' END,
       CASE WHEN p.kind = 'COMPANY'
            THEN CASE WHEN EXISTS (SELECT 1 FROM users u WHERE u.tenant_id = p.tenant_id AND u.role = '01' AND u.isactive
                                      AND u.deleted_at IS NULL AND COALESCE(trim(u.phone_number), '') <> '') THEN 'yes' ELSE 'NO - no company admin has a phone number' END
            ELSE CASE WHEN COALESCE(trim(i.phone), '') <> '' OR EXISTS (SELECT 1 FROM users u WHERE u.investor_id = p.investor_id AND u.role = '04'
                                      AND u.isactive AND u.deleted_at IS NULL AND COALESCE(trim(u.phone_number), '') <> '') THEN 'yes' ELSE 'NO - the investor has no phone number' END
       END
  FROM per_agreement p
  JOIN companies c ON c.id = p.tenant_id
  JOIN investors i ON i.id = p.investor_id
 WHERE p.status = 'ACTIVE' OR p.balance <> 0
 ORDER BY 1, 2, 3;
