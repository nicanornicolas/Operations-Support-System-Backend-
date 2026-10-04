-- =============================================================================
-- RB-2.1 — stable menu permission keys.
--
-- A menu item gets a stable `permission_key` that the API gate and the
-- `/{role}/menus` resolver both reference, so UI visibility and endpoint
-- enforcement cannot drift. Additive and idempotent.
--
-- Seed is deterministic first (`menu_id` when non-numeric, else `MENU_<idxno>`),
-- then a small curated rename makes the keys that endpoints reference semantic:
--
--   idxno  route                     permission_key
--   1      /dashboard                DASHBOARD
--   2      /customers                CUSTOMERS
--   3      /finance                  FINANCE
--   4      /alerts                   ALERTS
--   5      /network                  NETWORK
--   6      /portal                   PORTAL
--   7      /payments/integrations    PAYMENTS_INTEGRATIONS
--   8      /system                   SYSTEM
--   9      /reports                  REPORTS
--   12     /dashboard/customer       DASHBOARD_CUSTOMER
--   13     /dashboard/management     DASHBOARD_MANAGEMENT
--   15     /customers/all            CUSTOMERS_ALL
--   16     /customers/bindings       CUSTOMERS_BINDINGS
--   17     /customers/prospects      CUSTOMERS_PROSPECTS
--   18     /customers/tickets        CUSTOMERS_TICKETS
--   19     (finance plans)           FINANCE_PLANS
--   20     /finance/transactions     FINANCE_TRANSACTIONS
--   21     /finance/vouchers         FINANCE_VOUCHERS
--   22     /finance/billing          FINANCE_INVOICES
--   26     /network/mikrotik         NETWORK_MIKROTIK
--   27     /network/equipment        NETWORK_EQUIPMENT
--   43     /network/routers          NETWORK_ROUTERS
--   28     /portal/pppoe             PORTAL_PPPOE
--   33     /system/packages          SYSTEM_PACKAGES
--   34     /system/access            SYSTEM_ACCESS
--   35     /system/audit             SYSTEM_AUDIT
--   36     /system/users             SYSTEM_USERS
--   37     /reports/usage            REPORTS_USAGE
--   38     /reports/revenue          REPORTS_REVENUE
--   39     /reports/income           REPORTS_INCOME
--   40     /reports/peak-hours       REPORTS_PEAK_HOURS
--
-- Endpoint -> menu key continuity for the existing @PermissionKey ids:
--   SYSTEM_USER_CREATE/LIST/READ/UPDATE/ROLE_CHANGE/DELETE -> SYSTEM_USERS
--
-- Do NOT edit previously applied migrations. Numbered after V2026100303.
-- =============================================================================

ALTER TABLE menu_items ADD COLUMN IF NOT EXISTS permission_key varchar(100);

CREATE UNIQUE INDEX IF NOT EXISTS uq_menu_items_permission_key
    ON menu_items (permission_key)
    WHERE permission_key IS NOT NULL;

-- Deterministic seed.
UPDATE menu_items
   SET permission_key = CASE
           WHEN menu_id ~ '^[0-9]+$' THEN 'MENU_' || idxno::text
           ELSE menu_id
       END
 WHERE permission_key IS NULL;

-- Curated semantic renames.
UPDATE menu_items m
   SET permission_key = v.permission_key
  FROM (VALUES
        (1,  'DASHBOARD'),
        (2,  'CUSTOMERS'),
        (3,  'FINANCE'),
        (4,  'ALERTS'),
        (5,  'NETWORK'),
        (6,  'PORTAL'),
        (7,  'PAYMENTS_INTEGRATIONS'),
        (8,  'SYSTEM'),
        (9,  'REPORTS'),
        (12, 'DASHBOARD_CUSTOMER'),
        (13, 'DASHBOARD_MANAGEMENT'),
        (15, 'CUSTOMERS_ALL'),
        (16, 'CUSTOMERS_BINDINGS'),
        (17, 'CUSTOMERS_PROSPECTS'),
        (18, 'CUSTOMERS_TICKETS'),
        (19, 'FINANCE_PLANS'),
        (20, 'FINANCE_TRANSACTIONS'),
        (21, 'FINANCE_VOUCHERS'),
        (22, 'FINANCE_INVOICES'),
        (26, 'NETWORK_MIKROTIK'),
        (27, 'NETWORK_EQUIPMENT'),
        (43, 'NETWORK_ROUTERS'),
        (28, 'PORTAL_PPPOE'),
        (33, 'SYSTEM_PACKAGES'),
        (34, 'SYSTEM_ACCESS'),
        (35, 'SYSTEM_AUDIT'),
        (36, 'SYSTEM_USERS'),
        (37, 'REPORTS_USAGE'),
        (38, 'REPORTS_REVENUE'),
        (39, 'REPORTS_INCOME'),
        (40, 'REPORTS_PEAK_HOURS')
       ) AS v(idxno, permission_key)
 WHERE m.idxno = v.idxno
   AND m.permission_key IS DISTINCT FROM v.permission_key;
