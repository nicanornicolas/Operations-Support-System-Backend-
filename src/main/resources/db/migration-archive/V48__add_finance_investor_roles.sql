-- =============================================================================
-- Migration: V48__add_finance_investor_roles.sql
-- Description: Adds Role '03' (Finance Manager) and '04' (Investor) to the 
--              RBAC master tables and configures baseline permissions.
-- =============================================================================

INSERT INTO roles (role_code, name, description) VALUES
    ('03', 'Finance Manager', 'Full management of company financial ledgers, reconciliations, and reporting'),
    ('04', 'Investor', 'Read-only financial visibility into assigned router infrastructure and revenue share')
ON CONFLICT (role_code) DO NOTHING;

-- Add permissions for Finance Manager (role 03)
INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT r.idxno, m.idxno, true, true, true, false
FROM roles r, menu_items m
WHERE r.role_code = '03'
AND m.module IN ('FINANCE', 'PAYMENT_INTEGRATION', 'REPORTS')
ON CONFLICT DO NOTHING;

-- Add read-only permissions for Investor (role 04)
INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT r.idxno, m.idxno, true, false, false, false
FROM roles r, menu_items m
WHERE r.role_code = '04'
AND m.module IN ('INVESTOR_REPORTS', 'BILLING')
ON CONFLICT DO NOTHING;
