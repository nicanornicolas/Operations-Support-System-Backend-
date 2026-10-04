-- =============================================================================
-- RB-3 (A7) — catalog parity corrective seed (pre-flip gate).
--
-- Locked decision: "preserve current access". When ENFORCE would deny a role that
-- SecurityConfig allows today, the missing catalog flag is seeded here rather than
-- treated as a revocation. The Access toggles remain the way to tighten later.
--
-- Scope of THIS migration: the five modules staged for enforcement in Phase B
-- (systemsetup, finance, networkdevice, customer, network). No hidden API-only
-- permission keys are added: every menu key referenced by the new
-- @RequiresPermission annotations is already a curated nav key in V2026100304.
--
-- 02/03 rows are view-only: `ON CONFLICT ... DO UPDATE SET can_view = true` corrects
-- a legacy row that V2026100303 preserved with can_view=false, without touching the
-- mutation flags. The 03 NETWORK_MIKROTIK / NETWORK_EQUIPMENT rows deliberately
-- correct such a preserved false: SecurityConfig grants 03 GET /api/v1/network/**.
--
-- 05 (CUSTOMER) rows carry the mutation flags SecurityConfig grants for self-service
-- (device create/delete, subscription activate/renew, STK push).
--
-- A7 is still an operational pre-flip gate: re-run the SecurityConfig -> catalog diff
-- against prod/a clone for each module before it enters RBAC_ENFORCE_MODULES and
-- append any further gap discovered. /api/v1/investor/** (04) is deferred: the
-- InvestorController lives in the `domain` package and is not in the Phase B
-- allowlist yet; add its seed when that module is enforced.
--
-- Do NOT edit V2026092904/3004/3005/2026100201/2026100301/0302/0303/0304/0305.
-- =============================================================================

-- 1. View-only corrective grants (mutation flags are left untouched).
INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT r.idxno, m.idxno, true, false, false, false
  FROM (VALUES
        -- 02/03 staff: /system-setup read surfaces are authenticated() today.
        ('02', 'SYSTEM_ACCESS'),
        ('03', 'SYSTEM_ACCESS'),
        ('03', 'SYSTEM_PACKAGES'),
        -- 03 (FINANCE_MANAGER) read access explicitly named by SecurityConfig.
        ('03', 'FINANCE_TRANSACTIONS'),
        ('03', 'FINANCE_VOUCHERS'),
        ('03', 'NETWORK'),
        ('03', 'NETWORK_ROUTERS'),
        ('03', 'NETWORK_MIKROTIK'),
        ('03', 'NETWORK_EQUIPMENT')
       ) AS v(role_code, permission_key)
  JOIN roles r ON r.role_code = v.role_code
  JOIN menu_items m ON m.permission_key = v.permission_key
ON CONFLICT (role_id, menu_item_id) DO UPDATE SET can_view = true;

-- 2. 05 (CUSTOMER) self-service: reproduce the mutation access SecurityConfig grants.
INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT r.idxno, m.idxno, true, v.can_create, v.can_edit, v.can_delete
  FROM (VALUES
        -- customer-devices POST/DELETE are allowed for CUSTOMER at SecurityConfig:346.
        ('05', 'CUSTOMERS',    true,  false, true),
        -- subscriptions activate/renew (EDIT) and payments/stk-push (CREATE) at :344-345.
        ('05', 'PORTAL_PPPOE', true,  true,  false)
       ) AS v(role_code, permission_key, can_create, can_edit, can_delete)
  JOIN roles r ON r.role_code = v.role_code
  JOIN menu_items m ON m.permission_key = v.permission_key
ON CONFLICT (role_id, menu_item_id) DO UPDATE
  SET can_view = true,
      can_create = EXCLUDED.can_create,
      can_edit = EXCLUDED.can_edit,
      can_delete = EXCLUDED.can_delete;
