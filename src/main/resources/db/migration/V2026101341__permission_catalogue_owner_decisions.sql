-- Permission catalogue: the owner's decisions of 2026-10-13 on the actions a role may do
-- today (hard-coded role rule) that the catalogue did not grant. Each grant below keeps
-- that role's present access once the catalogue is enforced; what is absent here was
-- decided against, and that role loses the action at enforcement.
--
-- Grants only widen: an existing wider grant is never narrowed. A role or permission key
-- that does not exist in this database is skipped with a notice (the nav-* keys are
-- created by the frontend's menu sync, not by a migration).
--
-- A grant of "view" also shows the screen in that role's sidebar.
--
-- Decided against, so NOT granted here:
--   management (02): Settings (view, change, test gateway); Link MikroTik (view, link);
--                    triggering or force-posting M-Pesa reconciliation
--   finance (03):    tickets; add time / pause / resume a subscriber; pending routers
--   investor (04):   tickets
--   customer (05):   tickets are to be "create and view own" only; granted in a later
--                    migration, together with the code that limits a customer to their own
DO $$
DECLARE
    g       record;
    v_role  bigint;
    v_menu  bigint;
BEGIN
    FOR g IN
        SELECT * FROM (VALUES
            -- 1. company admin: M-Pesa reconciliation
            ('01', 'MENU-FINANCE-RECONCILIATION', true,  true,  false, false),
            -- 2. management / customer care: tickets
            ('02', 'CUSTOMERS_TICKETS',           true,  true,  true,  false),
            -- 3. management / customer care: read-only screens
            ('02', 'MENU_10',                     true,  false, false, false),   -- admin dashboard
            ('02', 'DASHBOARD_MANAGEMENT',        true,  false, false, false),   -- operations cockpit
            ('02', 'FINANCE_TRANSACTIONS',        true,  false, false, false),   -- payments list
            ('02', 'nav-network_live-sessions',   true,  false, false, false),
            ('02', 'NETWORK_ROUTERS',             true,  false, false, false),   -- outages, router list
            ('02', 'nav-system_companies',        true,  false, false, false),
            -- 4. management: equipment register
            ('02', 'NETWORK_EQUIPMENT',           true,  true,  true,  false),
            -- 7. finance: subscriber hub and search, operations cockpit
            ('03', 'CUSTOMERS',                   true,  false, false, false),
            ('03', 'DASHBOARD_MANAGEMENT',        true,  false, false, false)
        ) AS t(role_code, permission_key, v, c, e, d)
    LOOP
        SELECT idxno INTO v_role FROM roles WHERE role_code = g.role_code;
        SELECT idxno INTO v_menu FROM menu_items WHERE permission_key = g.permission_key ORDER BY idxno LIMIT 1;
        IF v_role IS NULL OR v_menu IS NULL THEN
            RAISE NOTICE 'PERMISSION_GRANT skipped role=% key=% (role or key not in this database)',
                g.role_code, g.permission_key;
            CONTINUE;
        END IF;
        INSERT INTO role_menu_permissions AS p (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
        VALUES (v_role, v_menu, g.v, g.c, g.e, g.d)
        ON CONFLICT (role_id, menu_item_id) DO UPDATE
           SET can_view   = coalesce(p.can_view, false)   OR EXCLUDED.can_view,
               can_create = coalesce(p.can_create, false) OR EXCLUDED.can_create,
               can_edit   = coalesce(p.can_edit, false)   OR EXCLUDED.can_edit,
               can_delete = coalesce(p.can_delete, false) OR EXCLUDED.can_delete;
    END LOOP;
END $$;
