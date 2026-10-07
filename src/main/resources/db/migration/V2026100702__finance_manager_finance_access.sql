-- Finance manager (role 03) works the whole finance module (owner decision 2026-10-07).
-- Until now the role was refused on the ledger, trial balance, profit and loss, expenses,
-- statements, invoices and M-Pesa reconciliation, and those screens were missing from its
-- sidebar. The API rules are opened in the same release (SecurityConfig and the finance
-- controllers); this seeds the matching permissions, the same as management (02) holds.
INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT r.idxno, m.idxno, true, v.can_write, v.can_write, v.can_write
  FROM (VALUES
        ('nav-finance_ledger',            true),
        ('nav-finance_expenses',          true),
        ('nav-finance_statements',        true),
        ('nav-finance_billing_invoices',  true),
        ('nav-finance_billing_payments',  true),
        ('MENU-FINANCE-RECONCILIATION',   true),
        ('REPORTS',                       false),
        ('REPORTS_INCOME',                false),
        ('REPORTS_REVENUE',               false)
       ) AS v(permission_key, can_write)
  JOIN roles r ON r.role_code = '03'
  JOIN menu_items m ON m.permission_key = v.permission_key
ON CONFLICT (role_id, menu_item_id) DO UPDATE
   SET can_view = true,
       can_create = EXCLUDED.can_create OR role_menu_permissions.can_create,
       can_edit   = EXCLUDED.can_edit   OR role_menu_permissions.can_edit,
       can_delete = EXCLUDED.can_delete OR role_menu_permissions.can_delete;
