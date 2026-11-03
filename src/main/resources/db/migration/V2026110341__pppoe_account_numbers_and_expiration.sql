-- PPPoE self-renewal (2026-11-03).
--
-- 1. Every PPPoE account gets a short, stable account number: what the customer types as the
--    M-Pesa "Account Number" when paying the paybill, and what the "Renew my internet" page asks
--    for. Company letters (CMP-BDK-001 -> BDK) + the customer's number, at least 4 digits
--    (BDK0069). The customer's number is unique across companies, so account numbers are unique
--    on a paybill shared by several companies. A second account of the same customer gets a
--    letter (BDK0069B). It never changes, not even when the username does.
ALTER TABLE pppoe_accounts ADD COLUMN IF NOT EXISTS account_number varchar(20);

WITH numbered AS (
    SELECT a.id,
           coalesce(nullif(upper(coalesce(substring(a.company_id FROM '^[A-Za-z]+-([A-Za-z0-9]+)-'),
                                          left(regexp_replace(coalesce(a.company_id, ''), '[^A-Za-z0-9]', '', 'g'), 3))), ''),
                    'AC')
               || lpad(a.customer_idxno::text, 4, '0') AS base,
           row_number() OVER (PARTITION BY a.customer_idxno ORDER BY a.created_at, a.id) AS rn
      FROM pppoe_accounts a
     WHERE a.account_number IS NULL
       AND a.customer_idxno IS NOT NULL
)
UPDATE pppoe_accounts a
   SET account_number = n.base || CASE WHEN n.rn = 1 THEN '' ELSE chr(64 + n.rn::int) END
  FROM numbered n
 WHERE n.id = a.id;

CREATE UNIQUE INDEX IF NOT EXISTS uq_pppoe_accounts_account_number
    ON pppoe_accounts (upper(account_number)) WHERE account_number IS NOT NULL;

-- 2. An account renewed after an earlier expiry kept that expiry's "disconnect attempted"
--    marks, so the 5-minute disconnect job skipped it at its next expiry. Clear them on every
--    account that is running again (the application now clears them on renewal).
UPDATE pppoe_accounts
   SET disconnect_attempted_at = NULL, disconnect_confirmed_at = NULL, disconnect_attempt_count = 0
 WHERE status = 'ACTIVE' AND disconnect_attempted_at IS NOT NULL;

-- 3. The expiry date goes to FreeRADIUS as an Expiration entry (as hotspot logins already have):
--    FreeRADIUS refuses the login from that moment and shortens every session to end there,
--    whether or not the expiry jobs ran. Session-Timeout alone was a fixed number of seconds
--    sent again at every login. Written here for the subscriptions running now; the
--    application writes it from now on whenever a PPPoE plan is written.
INSERT INTO radcheck (username, attribute, op, value, tenant_id)
SELECT DISTINCT ON (a.username)
       a.username, 'Expiration', ':=', to_char(s.expiry_date::timestamp, 'DD Mon YYYY HH24:MI:SS'), a.tenant_id
  FROM pppoe_accounts a
  JOIN pppoe_subscriptions s ON s.account_id = a.id
 WHERE a.status = 'ACTIVE'
   AND s.status = 'ACTIVE'
   AND s.paused_at IS NULL
   AND s.expiry_date IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM radcheck r WHERE r.username = a.username AND r.attribute = 'Expiration')
 ORDER BY a.username, s.expiry_date DESC
ON CONFLICT DO NOTHING;
