-- 18: Before merging mogada's V2026101603 (one username/email/phone per account across ALL companies).
-- READ-ONLY, one statement. Every row is a value two or more accounts already share: after that
-- migration, saving any of those accounts with a change to its username, email, phone, role or
-- company is refused (LOGIN_TAKEN), and the later account cannot sign in by that value.
-- No rows = the migration's uniqueness rule fits today's data.
WITH ids AS (
    SELECT 'U' AS t, u.idxno AS id, u.role, c.code AS company,
           lower(btrim(u.username)) AS username, lower(btrim(u.email)) AS email,
           regexp_replace(coalesce(u.phone_number, ''), '[^0-9]', '', 'g') AS digits
      FROM users u
      LEFT JOIN companies c ON c.id = u.tenant_id
    UNION ALL
    SELECT 'A', a.idxno, 'SYSADMIN', NULL,
           lower(btrim(a.username)), lower(btrim(a.email)),
           regexp_replace(coalesce(a.phonenumber, ''), '[^0-9]', '', 'g')
      FROM apiuser a
), vals AS (
    SELECT t, id, role, company, 'username' AS kind, NULLIF(username, '') AS value FROM ids
    UNION ALL
    SELECT t, id, role, company, 'email', NULLIF(email, '') FROM ids
    UNION ALL
    SELECT t, id, role, company, 'phone',
           CASE WHEN length(digits) < 7 THEN NULL
                WHEN length(digits) = 10 AND left(digits, 1) = '0' THEN '254' || substr(digits, 2)
                WHEN length(digits) = 9 AND left(digits, 1) IN ('7', '1') THEN '254' || digits
                ELSE digits END
      FROM ids
)
SELECT kind, value, count(DISTINCT (t, id)) AS accounts,
       string_agg(DISTINCT coalesce(company, 'platform') || ' / role ' || role, ', ') AS held_by
  FROM vals
 WHERE value IS NOT NULL
 GROUP BY kind, value
HAVING count(DISTINCT (t, id)) > 1
 ORDER BY accounts DESC, kind, value;
