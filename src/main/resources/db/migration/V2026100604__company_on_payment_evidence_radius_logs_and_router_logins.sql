-- Tenancy step 2b: the tables that hold company data and had no company column.
--
--   mpesa_transaction_status_audit   raw M-Pesa answers (phone numbers, amounts)
--   payment_gateway_events           raw gateway events
--       -> company column, filled from the payment the row refers to (checkout request id or
--          receipt), else from the company the work runs under. It stays OPTIONAL: an answer
--          for a reference that matches no payment belongs to no company yet, and is for the
--          platform administrator only.
--   pppoe_radius_logs                -> company of the PPPoE account with that username
--   network_credentials              -> company of the routers that use the login profile
--       -> company column, mandatory when every existing row could be given one.
--
-- Decided, no change here:
--   orphaned_mpesa_callbacks         platform table: a callback that matched no payment has no
--                                    company by definition. Platform administrator only.
--   user_notifications, notification_logs, notification_campaigns, notification_templates
--                                    no code reads or writes them: legacy, removed in clean-up.
--
-- Like V2026100603, this migration never stops the application from starting: a table whose
-- rows could not all be given a company is left optional and reported.

ALTER TABLE mpesa_transaction_status_audit ADD COLUMN IF NOT EXISTS tenant_id uuid REFERENCES companies (id);
ALTER TABLE payment_gateway_events         ADD COLUMN IF NOT EXISTS tenant_id uuid REFERENCES companies (id);
ALTER TABLE pppoe_radius_logs              ADD COLUMN IF NOT EXISTS tenant_id uuid REFERENCES companies (id);
ALTER TABLE network_credentials            ADD COLUMN IF NOT EXISTS tenant_id uuid REFERENCES companies (id);

CREATE INDEX IF NOT EXISTS idx_mpesa_transaction_status_audit_tenant_id ON mpesa_transaction_status_audit (tenant_id);
CREATE INDEX IF NOT EXISTS idx_payment_gateway_events_tenant_id         ON payment_gateway_events (tenant_id);
CREATE INDEX IF NOT EXISTS idx_pppoe_radius_logs_tenant_id              ON pppoe_radius_logs (tenant_id);
CREATE INDEX IF NOT EXISTS idx_network_credentials_tenant_id            ON network_credentials (tenant_id);

COMMENT ON COLUMN mpesa_transaction_status_audit.tenant_id IS 'Optional: empty when the reference matches no payment (platform administrator only).';
COMMENT ON COLUMN payment_gateway_events.tenant_id         IS 'Optional: empty when the reference matches no payment (platform administrator only).';

-- The company of the payment a piece of gateway evidence refers to.
CREATE OR REPLACE FUNCTION app.tenant_for_payment_reference(p_checkout text, p_receipt text) RETURNS uuid
LANGUAGE plpgsql STABLE AS $$
DECLARE
    found uuid;
BEGIN
    IF COALESCE(p_checkout, '') <> '' THEN
        SELECT tenant_id INTO found FROM public.trigger_payments WHERE checkout_request_id = p_checkout LIMIT 1;
        IF found IS NULL THEN
            SELECT tenant_id INTO found FROM public.pppoe_payments WHERE checkout_request_id = p_checkout LIMIT 1;
        END IF;
        IF found IS NULL THEN
            SELECT tenant_id INTO found FROM public.payment_intents WHERE checkout_request_id = p_checkout LIMIT 1;
        END IF;
    END IF;
    IF found IS NULL AND COALESCE(p_receipt, '') <> '' THEN
        SELECT tenant_id INTO found FROM public.trigger_payments WHERE mpesa_receipt = p_receipt LIMIT 1;
        IF found IS NULL THEN
            SELECT tenant_id INTO found FROM public.pppoe_payments WHERE mpesa_receipt = p_receipt LIMIT 1;
        END IF;
        IF found IS NULL THEN
            SELECT tenant_id INTO found FROM public.mpesa_reconciliation_entry WHERE receipt_no = p_receipt LIMIT 1;
        END IF;
    END IF;
    RETURN found;
END $$;

CREATE OR REPLACE FUNCTION app.inherit_tenant_from_payment_reference() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    doc jsonb;
BEGIN
    IF NEW.tenant_id IS NULL THEN
        doc := to_jsonb(NEW);
        NEW.tenant_id := app.tenant_for_payment_reference(
            doc ->> 'checkout_request_id', COALESCE(doc ->> 'receipt_no', doc ->> 'receipt_number'));
        IF NEW.tenant_id IS NULL THEN
            NEW.tenant_id := app.tenant_id();      -- the company this work runs under, if any
        END IF;
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_inherit_tenant ON mpesa_transaction_status_audit;
CREATE TRIGGER trg_inherit_tenant BEFORE INSERT ON mpesa_transaction_status_audit
    FOR EACH ROW EXECUTE FUNCTION app.inherit_tenant_from_payment_reference();
DROP TRIGGER IF EXISTS trg_inherit_tenant ON payment_gateway_events;
CREATE TRIGGER trg_inherit_tenant BEFORE INSERT ON payment_gateway_events
    FOR EACH ROW EXECUTE FUNCTION app.inherit_tenant_from_payment_reference();

DROP TRIGGER IF EXISTS trg_inherit_tenant ON pppoe_radius_logs;
CREATE TRIGGER trg_inherit_tenant BEFORE INSERT ON pppoe_radius_logs
    FOR EACH ROW EXECUTE FUNCTION app.inherit_tenant_from_parent('pppoe_accounts', 'username', 'username');

DROP TRIGGER IF EXISTS trg_stamp_tenant ON network_credentials;
CREATE TRIGGER trg_stamp_tenant BEFORE INSERT ON network_credentials
    FOR EACH ROW EXECUTE FUNCTION app.stamp_tenant();

-- Existing rows.
UPDATE mpesa_transaction_status_audit a
   SET tenant_id = app.tenant_for_payment_reference(a.checkout_request_id, a.receipt_no)
 WHERE a.tenant_id IS NULL AND (a.checkout_request_id IS NOT NULL OR a.receipt_no IS NOT NULL);

UPDATE payment_gateway_events e
   SET tenant_id = app.tenant_for_payment_reference(e.checkout_request_id, e.receipt_number)
 WHERE e.tenant_id IS NULL;

UPDATE pppoe_radius_logs l
   SET tenant_id = (SELECT pa.tenant_id FROM pppoe_accounts pa WHERE pa.username = l.username LIMIT 1)
 WHERE l.tenant_id IS NULL;

-- a login profile takes the company of its routers, when they all belong to one company
UPDATE network_credentials c
   SET tenant_id = r.tenant_id
  FROM (SELECT credential_id, min(tenant_id::text)::uuid AS tenant_id
          FROM network_routers
         WHERE credential_id IS NOT NULL AND tenant_id IS NOT NULL
         GROUP BY credential_id
        HAVING count(DISTINCT tenant_id) = 1) r
 WHERE c.tenant_id IS NULL AND r.credential_id = c.id;

-- Mandatory where every row has a company.
DO $$
DECLARE
    t       text;
    missing bigint;
BEGIN
    SET LOCAL lock_timeout = '10s';
    FOREACH t IN ARRAY ARRAY['pppoe_radius_logs', 'network_credentials'] LOOP
        BEGIN
            EXECUTE format('SELECT count(*) FROM public.%I WHERE tenant_id IS NULL', t) INTO missing;
            IF missing > 0 THEN
                RAISE WARNING 'COMPANY_NOT_MANDATORY table=% reason=rows_without_company rows=%', t, missing;
                CONTINUE;
            END IF;
            EXECUTE format('ALTER TABLE public.%I ALTER COLUMN tenant_id SET NOT NULL', t);
        EXCEPTION
            WHEN lock_not_available THEN
                RAISE WARNING 'COMPANY_NOT_MANDATORY table=% reason=table_busy', t;
            WHEN not_null_violation THEN
                RAISE WARNING 'COMPANY_NOT_MANDATORY table=% reason=rows_without_company', t;
        END;
    END LOOP;
    RAISE NOTICE 'COMPANY_EVIDENCE status_audit_without_company=% gateway_events_without_company=%',
        (SELECT count(*) FROM mpesa_transaction_status_audit WHERE tenant_id IS NULL),
        (SELECT count(*) FROM payment_gateway_events WHERE tenant_id IS NULL);
END $$;
