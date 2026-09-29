-- =============================================================================
-- Migration: V2026090401__align_roles_and_routes_daraja.sql
-- Description: Aligns menu routes to canonical paths, rewrites role-menu
--              permissions per the master role matrix (01/02 finance, 03 ops
--              only, 04 investor-scoped), and seeds the M-Pesa Reconciliation
--              menu. menu_items/roles/role_menu_permissions are an EXTERNAL
--              baseline (no Flyway DDL), so the whole script is defensive:
--              it only runs when the tables already exist.
-- =============================================================================

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'menu_items') THEN

        -- ------------------------------------------------------------------
        -- Step A — Route normalizations (canonical paths win)
        -- ------------------------------------------------------------------
        UPDATE menu_items SET route = '/system/packages'          WHERE route IN ('/finance/packages', '/packages', '/system/internet-packages');
        UPDATE menu_items SET route = '/dashboard/overview'       WHERE route = '/dashboard/admin';
        UPDATE menu_items SET route = '/customers/all'            WHERE route IN ('/customers/active', '/customers/directory');
        UPDATE menu_items SET route = '/customers/bindings'       WHERE route IN ('/customers/ip-bindings', '/network/ip-mapping', '/network/ip-mappings');
        UPDATE menu_items SET route = '/network/routers'          WHERE route IN ('/routers', '/network-routers');
        UPDATE menu_items SET route = '/finance/ledger'           WHERE route = '/finance/coa';
        UPDATE menu_items SET route = '/finance/billing/payments' WHERE route = '/finance/payments';
        UPDATE menu_items SET route = '/finance/billing/invoices' WHERE route = '/finance/invoices';
        UPDATE menu_items SET route = '/finance/vouchers'         WHERE route IN ('/vouchers', '/prepaid');
        UPDATE menu_items SET route = '/finance/investor'         WHERE route = '/investor/dashboard';

        -- Upsert canonical rows idempotently (menu_id is the stable unique key)
        INSERT INTO menu_items (menu_id, label, route, icon, sort_order, is_active, created_at)
        SELECT 'MENU-SYSTEM-PACKAGES', 'Packages', '/system/packages', 'package', 90, true, now()
        WHERE NOT EXISTS (SELECT 1 FROM menu_items WHERE route = '/system/packages' OR menu_id = 'MENU-SYSTEM-PACKAGES');

        INSERT INTO menu_items (menu_id, label, route, icon, sort_order, is_active, created_at)
        SELECT 'MENU-FINANCE-RECONCILIATION', 'M-Pesa Reconciliation', '/finance/reconciliation', 'autorenew', 95, true, now()
        WHERE NOT EXISTS (SELECT 1 FROM menu_items WHERE route = '/finance/reconciliation' OR menu_id = 'MENU-FINANCE-RECONCILIATION');

        INSERT INTO menu_items (menu_id, label, route, icon, sort_order, is_active, created_at)
        SELECT 'MENU-FINANCE-INVESTOR', 'Investor Portal', '/finance/investor', 'attach_money', 96, true, now()
        WHERE NOT EXISTS (SELECT 1 FROM menu_items WHERE route = '/finance/investor' OR menu_id = 'MENU-FINANCE-INVESTOR');

        -- ------------------------------------------------------------------
        -- Step B — Role matrix rewrites (keyed on route, NOT module)
        -- ------------------------------------------------------------------
        -- Roles 02 (Management) & 05 (Customer) — create if missing.
        -- Guarded on role_code OR name (both columns are unique).
        IF NOT EXISTS (SELECT 1 FROM roles WHERE role_code = '02' OR name = 'Management') THEN
            INSERT INTO roles (role_code, name, description)
            VALUES ('02', 'Management', 'Analytics and finance view/edit scope (no deletions)');
        END IF;

        IF NOT EXISTS (SELECT 1 FROM roles WHERE role_code = '05' OR name = 'Customer') THEN
            INSERT INTO roles (role_code, name, description)
            VALUES ('05', 'Customer', 'Customer self-service portal access');
        END IF;

        -- Role 03 → "Staff / NOC": retain ops-only menu permissions.
        UPDATE roles SET name = 'Staff / NOC'
        WHERE role_code = '03'
          AND NOT EXISTS (SELECT 1 FROM roles WHERE name = 'Staff / NOC' AND role_code <> '03');

        DELETE FROM role_menu_permissions
        WHERE role_id = (SELECT idxno FROM roles WHERE role_code = '03')
          AND menu_item_id IN (
              SELECT idxno FROM menu_items
              WHERE route NOT IN (
                  '/customers/all',
                  '/customers/bindings',
                  '/network/routers',
                  '/network/equipment',
                  '/network/live-sessions',
                  '/customers/tickets',
                  '/portal/pppoe',
                  '/network/mikrotik'
              )
          );

        -- Role 02 → finance read/edit (view + edit only, no create/delete).
        INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
        SELECT r.idxno, m.idxno, true, false, true, false
        FROM roles r, menu_items m
        WHERE r.role_code = '02'
          AND m.route IN (
              '/analytics',
              '/system/packages',
              '/finance/ledger',
              '/finance/expenses',
              '/finance/statements',
              '/finance/vouchers',
              '/finance/billing/payments',
              '/finance/billing/invoices',
              '/finance/reconciliation'
          )
        ON CONFLICT (role_id, menu_item_id) DO NOTHING;

        -- Role 04 → reset to read-only investor view (scoped backend endpoint,
        -- NOT the /network router controller).
        DELETE FROM role_menu_permissions
        WHERE role_id = (SELECT idxno FROM roles WHERE role_code = '04');

        INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
        SELECT r.idxno, m.idxno, true, false, false, false
        FROM roles r, menu_items m
        WHERE r.role_code = '04'
          AND m.route = '/finance/investor'
        ON CONFLICT (role_id, menu_item_id) DO NOTHING;

    END IF;
END $$;