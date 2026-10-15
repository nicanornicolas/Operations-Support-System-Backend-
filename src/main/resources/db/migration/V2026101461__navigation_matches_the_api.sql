-- Sidebar entries match what each role's API rules allow (sprint BE-07, gap register #8).
-- Earlier catalogue migrations only widened grants; these are the owner's decisions of
-- 2026-10-12/13 that narrow or add one, each on its own line. A role or key missing from
-- this database is skipped with a notice. Rows are updated, never deleted.
DO $$
DECLARE
    g       record;
    v_role  bigint;
    v_menu  bigint;
    n       int;
BEGIN
    FOR g IN
        SELECT * FROM (VALUES
            -- finance (03): Analytics, read only (decision 4)
            ('03', 'nav-analytics',     true,  false, false, false),
            -- finance (03): the equipment register is refused by the API
            ('03', 'NETWORK_EQUIPMENT', false, false, false, false),
            -- finance (03): packages are read only since role rules landed (decision 2)
            ('03', 'FINANCE_PLANS',     true,  false, false, false),
            ('03', 'SYSTEM_PACKAGES',   true,  false, false, false),
            -- investor (04): only the investor screens; staff pages answered empty or refused
            ('04', 'CUSTOMERS_ALL',     false, false, false, false),
            ('04', 'MENU_14',           false, false, false, false),
            ('04', 'DASHBOARD',         false, false, false, false),
            ('04', 'NETWORK',           false, false, false, false),
            -- customer (05): no customer register actions (staff only since role rules landed)
            ('05', 'CUSTOMERS',         true,  false, false, false)
        ) AS t(role_code, permission_key, v, c, e, d)
    LOOP
        SELECT idxno INTO v_role FROM roles WHERE role_code = g.role_code;
        IF v_role IS NULL THEN
            RAISE NOTICE 'NAVIGATION skipped role=% (not in this database)', g.role_code;
            CONTINUE;
        END IF;
        n := 0;
        FOR v_menu IN SELECT idxno FROM menu_items WHERE permission_key = g.permission_key LOOP
            n := n + 1;
            INSERT INTO role_menu_permissions AS p (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
            VALUES (v_role, v_menu, g.v, g.c, g.e, g.d)
            ON CONFLICT (role_id, menu_item_id) DO UPDATE
               SET can_view = EXCLUDED.can_view, can_create = EXCLUDED.can_create,
                   can_edit = EXCLUDED.can_edit, can_delete = EXCLUDED.can_delete;
        END LOOP;
        IF n = 0 THEN
            RAISE NOTICE 'NAVIGATION skipped key=% (not in this database)', g.permission_key;
        END IF;
    END LOOP;

    -- /system/packages is listed twice ("Internet Packages" and "Plans & Packages"). The API
    -- asks for SYSTEM_PACKAGES; the second entry is hidden, its grants kept.
    UPDATE menu_items SET is_active = false
     WHERE permission_key = 'FINANCE_PLANS' AND route = '/system/packages'
       AND EXISTS (SELECT 1 FROM menu_items s WHERE s.permission_key = 'SYSTEM_PACKAGES' AND s.route = '/system/packages' AND s.is_active);
END $$;
