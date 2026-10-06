-- =============================================================================
-- RB-5.1 — company roles may view company revenue on the investor page.
--
-- /revenue is now scoped: SYSADMIN (platform/selected company), 01/02/03 (own
-- company), 04 (own routers). /agreements and /billing-snapshots stay SYSADMIN-only.
-- This grants can_view on the investor menu to the company roles.
--
-- The menu row for /finance/investor is menu_items.idxno 45, permission_key
-- `MENU-FINANCE-INVESTOR` (V2026092904). Reference data already inserted
-- role_menu_permissions rows for that menu with can_view=false, so this MUST use
-- DO UPDATE (a plain DO NOTHING would leave the rows invisible). Only can_view is
-- touched; the other flags are preserved.
--
-- Additive; numbered after V2026100308. Never edit an applied migration.
-- =============================================================================

INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT r.idxno, m.idxno, true, false, false, false
  FROM (VALUES ('01'), ('02'), ('03')) AS v(role_code)
  JOIN roles r ON r.role_code = v.role_code
  JOIN menu_items m ON m.permission_key = 'MENU-FINANCE-INVESTOR'
ON CONFLICT (role_id, menu_item_id) DO UPDATE SET can_view = true;
