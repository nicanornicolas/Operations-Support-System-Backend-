-- Permission catalogue: a customer (role 05) may view and create tickets.
--
-- Owner decision of 2026-10-13: a customer raises and follows their own tickets, nothing
-- more. "Their own" is kept by the ticket service since the same day (a customer's list
-- holds only tickets raised by or for their account, another customer's ticket is "not
-- found", assigning and status changes are for staff). This grant only says the customer
-- may use the ticket screen at all once permissions are enforced. Commenting is a
-- "create"; no edit and no delete.
--
-- A view grant also shows the Support Tickets screen in the customer's sidebar.
DO $$
DECLARE
    v_role bigint;
    v_menu bigint;
BEGIN
    SELECT idxno INTO v_role FROM roles WHERE role_code = '05';
    SELECT idxno INTO v_menu FROM menu_items WHERE permission_key = 'CUSTOMERS_TICKETS';
    IF v_role IS NULL OR v_menu IS NULL THEN
        RAISE NOTICE 'PERMISSION_GRANT skipped role=05 key=CUSTOMERS_TICKETS (role or key not in this database)';
        RETURN;
    END IF;
    INSERT INTO role_menu_permissions AS p (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
    VALUES (v_role, v_menu, true, true, false, false)
    ON CONFLICT (role_id, menu_item_id) DO UPDATE
       SET can_view   = true,
           can_create = true;
END $$;
