-- Sidebar entry and permissions for the investor set-up screen (/finance/investors).
-- SYSADMIN: everything. Company admin (01): view, and create/edit for router assignment
-- (the API narrows what a company admin may create; see InvestorRegistryController).
-- Also: an investor may read their own agreements and month-end statements, which share the
-- investor revenue menu already granted to role 04 (V2026100308).

INSERT INTO menu_items (parent_id, label, route, icon, sort_order, is_active, menu_id, permission_key)
SELECT 0, 'Investors', '/finance/investors', 'users', 335, true, 'nav-finance_investors', 'nav-finance_investors'
 WHERE NOT EXISTS (SELECT 1 FROM menu_items WHERE permission_key = 'nav-finance_investors');

INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT r.idxno, m.idxno, true, true, true, v.can_delete
  FROM (VALUES ('SYSADMIN', true), ('01', false)) AS v(role_code, can_delete)
  JOIN roles r ON r.role_code = v.role_code
  JOIN menu_items m ON m.permission_key = 'nav-finance_investors'
ON CONFLICT (role_id, menu_item_id) DO UPDATE
   SET can_view = true, can_create = true, can_edit = true, can_delete = EXCLUDED.can_delete;
