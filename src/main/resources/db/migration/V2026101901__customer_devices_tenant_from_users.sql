-- customer_devices.customer_idxno references users(idxno) since V2026100905, but the trigger
-- that fills customer_devices.tenant_id still looked the owner up in customers by that number,
-- so a new device took the company of whichever customers row happened to share the id (or
-- none). Point it at users, the table the foreign key uses.
DROP TRIGGER IF EXISTS trg_inherit_tenant ON public.customer_devices;
CREATE TRIGGER trg_inherit_tenant BEFORE INSERT OR UPDATE ON public.customer_devices
    FOR EACH ROW EXECUTE FUNCTION app.inherit_tenant_from_parent('users', 'idxno', 'customer_idxno');
