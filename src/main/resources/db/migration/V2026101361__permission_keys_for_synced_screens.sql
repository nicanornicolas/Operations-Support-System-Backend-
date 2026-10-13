-- Permissions: the keys whose screens were added by the frontend's menu sync now also come
-- from a migration.
--
-- Eight of them are named by @RequiresPermission in the code. A key named in code but
-- missing from menu_items is a warning while permissions are in SHADOW and stops the
-- application at start-up once they are enforced. Production has all eighteen (checked
-- 2026-10-12), so this changes nothing there; it makes a new or restored database safe.
--
-- A key that exists is left exactly as it is. A key created here gets full access for
-- SYSADMIN only; what the other roles get is decided in the catalogue, not here.
DO $$
DECLARE
    k        record;
    v_menu   bigint;
    v_admin  bigint;
BEGIN
    SELECT idxno INTO v_admin FROM roles WHERE role_code = 'SYSADMIN';
    FOR k IN
        SELECT * FROM (VALUES
            ('nav-network_regions', 'Regions', '/network/regions', 'globe', 50),
            ('nav-network_locations', 'Locations', '/network/locations', 'map-pin', 60),
            ('nav-network_stations', 'Stations/POPs', '/network/stations', 'database', 70),
            ('nav-network_routers_onboard', 'Link MikroTik', '/network/routers/onboard', 'router', 90),
            ('nav-network_ip-pools', 'IP Pools', '/network/ip-pools', 'database', 110),
            ('nav-network_ip-mappings', 'IP Mappings', '/network/ip-mappings', 'network', 120),
            ('nav-network_live-sessions', 'Live Sessions', '/network/live-sessions', 'activity', 130),
            ('nav-communications_bulk-email', 'Bulk Email', '/communications/bulk-email', 'mail', 140),
            ('nav-finance_ledger', 'Chart of Accounts', '/finance/ledger', 'book-open', 170),
            ('nav-finance_expenses', 'Expenses', '/finance/expenses', 'receipt', 180),
            ('nav-finance_statements', 'Statements', '/finance/statements', 'file-text', 190),
            ('nav-finance_billing_payments', 'Payments', '/finance/billing/payments', 'credit-card', 230),
            ('nav-finance_billing_invoices', 'Invoices', '/finance/billing/invoices', 'file-text', 240),
            ('nav-analytics', 'Analytics', '/analytics', 'bar-chart-3', 250),
            ('nav-system_companies', 'Companies', '/system/companies', 'building-2', 260),
            ('nav-settings_alerts', 'Alert Channels', '/settings/alerts', 'bell', 310),
            ('nav-finance_investors', 'Investors', '/finance/investors', 'users', 335),
            ('nav-finance_investor_routers', 'Assigned Routers', '/finance/investor/routers', 'router', 340)
        ) AS t(permission_key, label, route, icon, sort_order)
    LOOP
        IF EXISTS (SELECT 1 FROM menu_items WHERE permission_key = k.permission_key) THEN
            CONTINUE;
        END IF;
        INSERT INTO menu_items (label, route, icon, sort_order, is_active, menu_id, permission_key)
        VALUES (k.label, k.route, k.icon, k.sort_order, true, k.permission_key, k.permission_key)
        RETURNING idxno INTO v_menu;
        RAISE NOTICE 'PERMISSION_KEY created key=%', k.permission_key;
        IF v_admin IS NOT NULL THEN
            INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
            VALUES (v_admin, v_menu, true, true, true, true)
            ON CONFLICT (role_id, menu_item_id) DO NOTHING;
        END IF;
    END LOOP;
END $$;
