-- One-off bridge, SCHEMA ONLY: production database (pre-2026-09-28 schema built by Hibernate auto-DDL,
-- old Flyway lineage 1..8, 2026071601, 2026071701) -> the V2026092900 baseline, so the app's Flyway can
-- baseline at 2026092900 and run every migration after it.
--
-- It changes no data except two conversions the new schema needs, both reversible:
--   * pppoe_payments.account_id (bigint) is renamed account_id_legacy_bigint, values kept; a new
--     uuid account_id column is added (the baseline's shape).
--   * radacct.acctinterval <= 0 becomes NULL (a negative interval is a write-path bug; V2026093008's
--     CHECK would otherwise fail). The old values are copied to bridge_radacct_acctinterval_backup first.
-- The old, empty invoices table and the old Flyway history are renamed aside, never dropped.
--
-- Run ONCE, by hand, in a maintenance window, with the old ibs-api STOPPED (it must not run against
-- the bridged schema), as the database owner (the role in DB_USERNAME):
--   docker exec -i ibs-postgres psql -U "$DB_USERNAME" -d ibsdb -v ON_ERROR_STOP=1 -1 < bridge-pre-baseline.sql
-- -1 makes it a single transaction: any error leaves the database exactly as it was.
-- Then deploy the new ibs-api; its Flyway baselines and migrates on start.

-- 0. Guard: only the old lineage, only a pre-baseline schema, only an empty old invoices table.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'flyway_schema_history') THEN
        RAISE EXCEPTION 'bridge refused: no flyway_schema_history (already bridged, or not this database)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '1')
       OR EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '2026092900') THEN
        RAISE EXCEPTION 'bridge refused: flyway_schema_history is not the old pre-baseline lineage';
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'refunds') THEN
        RAISE EXCEPTION 'bridge refused: schema already has baseline tables';
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = 'invoices' AND column_name = 'user_id')
       AND EXISTS (SELECT 1 FROM invoices) THEN
        RAISE EXCEPTION 'bridge refused: the old invoices table has rows; they need a mapping to the new invoices shape first';
    END IF;
END $$;

-- 1. Old Flyway history aside (with its indexes: the new table's primary key takes the same name).
ALTER TABLE flyway_schema_history RENAME TO flyway_schema_history_legacy;
ALTER INDEX IF EXISTS flyway_schema_history_pk RENAME TO flyway_schema_history_legacy_pk;
ALTER INDEX IF EXISTS flyway_schema_history_s_idx RENAME TO flyway_schema_history_legacy_s_idx;

-- 2. Tables the baseline has in another shape or that production lacks.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = 'invoices' AND column_name = 'user_id') THEN
        ALTER TABLE invoices RENAME TO invoices_pre_baseline;
        ALTER TABLE invoices_pre_baseline RENAME CONSTRAINT invoices_pkey TO invoices_pre_baseline_pkey;
        ALTER TABLE invoices_pre_baseline RENAME CONSTRAINT invoices_invoice_number_key TO invoices_pre_baseline_invoice_number_key;
        ALTER INDEX IF EXISTS idx_invoices_due_date RENAME TO idx_invoices_pre_baseline_due_date;
    END IF;
END $$;

CREATE TABLE public.invoices (
    id bigint NOT NULL,
    invoice_number character varying(50) NOT NULL,
    company_id character varying(50) NOT NULL,
    customer_id uuid NOT NULL,
    customer_idxno bigint,
    subscription_id uuid,
    package_id uuid,
    package_name character varying(100) NOT NULL,
    amount numeric(19,2) NOT NULL,
    tax_amount numeric(19,2) DEFAULT 0.00,
    status character varying(30) DEFAULT 'UNPAID'::character varying NOT NULL,
    due_date date NOT NULL,
    paid_at timestamp with time zone,
    payment_reference character varying(100),
    created_by_username character varying(100),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE public.refunds (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    amount numeric(19,2) NOT NULL,
    reason character varying(255) NOT NULL,
    status character varying(20) DEFAULT 'PENDING'::character varying NOT NULL,
    account_code character varying(50),
    station_id character varying(50),
    company_id character varying(50),
    created_at timestamp without time zone NOT NULL,
    processed_at timestamp without time zone
);

CREATE TABLE public.voucher_idempotency_keys (
    id bigint NOT NULL,
    company_id character varying(50) NOT NULL,
    endpoint character varying(40) NOT NULL,
    idempotency_key character varying(128) NOT NULL,
    request_hash character varying(64) NOT NULL,
    session_batch_id character varying(50),
    finance_batch_id uuid,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);

CREATE SEQUENCE public.invoices_id_seq START WITH 1 INCREMENT BY 1 NO MINVALUE NO MAXVALUE CACHE 1;
ALTER SEQUENCE public.invoices_id_seq OWNED BY public.invoices.id;
ALTER TABLE ONLY public.invoices ALTER COLUMN id SET DEFAULT nextval('public.invoices_id_seq'::regclass);
ALTER TABLE ONLY public.invoices ADD CONSTRAINT invoices_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.invoices ADD CONSTRAINT invoices_invoice_number_key UNIQUE (invoice_number);
CREATE INDEX idx_invoices_company_id ON public.invoices USING btree (company_id);
CREATE INDEX idx_invoices_company_status ON public.invoices USING btree (company_id, status);
CREATE INDEX idx_invoices_customer ON public.invoices USING btree (customer_id);
CREATE INDEX idx_invoices_customer_idxno ON public.invoices USING btree (customer_idxno);
CREATE INDEX idx_invoices_due_date ON public.invoices USING btree (due_date);
ALTER TABLE ONLY public.refunds ADD CONSTRAINT refunds_pkey PRIMARY KEY (id);
CREATE INDEX idx_refunds_company_id ON public.refunds USING btree (company_id);
CREATE INDEX idx_refunds_customer_id ON public.refunds USING btree (customer_id);
CREATE INDEX idx_refunds_status ON public.refunds USING btree (status);
CREATE SEQUENCE public.voucher_idempotency_keys_id_seq START WITH 1 INCREMENT BY 1 NO MINVALUE NO MAXVALUE CACHE 1;
ALTER SEQUENCE public.voucher_idempotency_keys_id_seq OWNED BY public.voucher_idempotency_keys.id;
ALTER TABLE ONLY public.voucher_idempotency_keys ALTER COLUMN id SET DEFAULT nextval('public.voucher_idempotency_keys_id_seq'::regclass);
ALTER TABLE ONLY public.voucher_idempotency_keys ADD CONSTRAINT voucher_idempotency_keys_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.voucher_idempotency_keys ADD CONSTRAINT uq_voucher_idempotency_keys UNIQUE (company_id, endpoint, idempotency_key);

-- pppoe_payments.account_id: a bigint cannot reference pppoe_accounts.id (uuid). The old values stay,
-- renamed; the uuid column the application writes is added (same steps as archived V2026092601).
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = 'pppoe_payments'
               AND column_name = 'account_id' AND data_type <> 'uuid') THEN
        ALTER TABLE pppoe_payments RENAME COLUMN account_id TO account_id_legacy_bigint;
        ALTER INDEX IF EXISTS idx_pppoe_payments_account_id RENAME TO idx_pppoe_payments_account_id_legacy_bigint;
        ALTER TABLE pppoe_payments ADD COLUMN account_id uuid;
    END IF;
END $$;
CREATE INDEX IF NOT EXISTS idx_pppoe_payments_account_id_legacy_bigint ON public.pppoe_payments USING btree (account_id_legacy_bigint);
CREATE INDEX IF NOT EXISTS idx_pppoe_payments_account_id ON public.pppoe_payments USING btree (account_id);

-- 3. Everything else the baseline has, generated from the production and baseline catalogs.
-- 3a. Columns the baseline has and production lacks (generated from the catalogs).
ALTER TABLE public.api_idempotency_cache ADD COLUMN IF NOT EXISTS body_hash character varying(64);
ALTER TABLE public.asset_item ADD COLUMN IF NOT EXISTS data_quality character varying(20) DEFAULT 'VERIFIED'::character varying NOT NULL;
ALTER TABLE public.asset_item ADD COLUMN IF NOT EXISTS installed_at timestamp without time zone;
ALTER TABLE public.asset_item_history ADD COLUMN IF NOT EXISTS change_types text[];
ALTER TABLE public.asset_item_history ADD COLUMN IF NOT EXISTS changes jsonb;
ALTER TABLE public.asset_item_history ADD COLUMN IF NOT EXISTS operator_username character varying(100);
ALTER TABLE public.asset_item_history ADD COLUMN IF NOT EXISTS reason character varying(500);
ALTER TABLE public.hotspot_session ADD COLUMN IF NOT EXISTS device_locked boolean DEFAULT false NOT NULL;
ALTER TABLE public.network_ip_pool ADD COLUMN IF NOT EXISTS company_id character varying(50);
ALTER TABLE public.orphaned_mpesa_callbacks ADD COLUMN IF NOT EXISTS amount numeric(19,2);
ALTER TABLE public.orphaned_mpesa_callbacks ADD COLUMN IF NOT EXISTS match_state character varying(20);
ALTER TABLE public.orphaned_mpesa_callbacks ADD COLUMN IF NOT EXISTS matched_payment_id uuid;
ALTER TABLE public.orphaned_mpesa_callbacks ADD COLUMN IF NOT EXISTS mpesa_receipt character varying(100);
ALTER TABLE public.orphaned_mpesa_callbacks ADD COLUMN IF NOT EXISTS payer_phone character varying(20);
ALTER TABLE public.pppoe_packages ADD COLUMN IF NOT EXISTS max_devices integer DEFAULT 1 NOT NULL;
ALTER TABLE public.trigger_payments ADD COLUMN IF NOT EXISTS customer_idxno bigint;
ALTER TABLE public.trigger_payments ADD COLUMN IF NOT EXISTS idempotency_body_hash character varying(64);
ALTER TABLE public.trigger_payments ADD COLUMN IF NOT EXISTS provisioned_at timestamp without time zone;
ALTER TABLE public.trigger_payments ADD COLUMN IF NOT EXISTS provisioning_attempts integer DEFAULT 0;
ALTER TABLE public.trigger_payments ADD COLUMN IF NOT EXISTS provisioning_last_attempt_at timestamp without time zone;
ALTER TABLE public.trigger_payments ADD COLUMN IF NOT EXISTS provisioning_last_error character varying(500);
ALTER TABLE public.trigger_payments ADD COLUMN IF NOT EXISTS settled_at timestamp without time zone;
ALTER TABLE public.trigger_payments ADD COLUMN IF NOT EXISTS station_code character varying(50);
ALTER TABLE public.trigger_payments ADD COLUMN IF NOT EXISTS tv_entitlement_id uuid;
ALTER TABLE public.trigger_payments ADD COLUMN IF NOT EXISTS verify_phone character varying(20);
ALTER TABLE public.voucher_batches ADD COLUMN IF NOT EXISTS session_batch_id character varying(50);
ALTER TABLE public.voucher_batches ADD COLUMN IF NOT EXISTS station_id character varying(50);

-- 3b. Widen varchar columns the baseline has wider (never narrowed; text stays text).
ALTER TABLE public.apiuser ALTER COLUMN phonenumber TYPE character varying(255);
ALTER TABLE public.apiuser ALTER COLUMN username TYPE character varying(255);
ALTER TABLE public.expenses ALTER COLUMN expense_type TYPE character varying(100);
ALTER TABLE public.expenses ALTER COLUMN payment_method TYPE character varying(50);
ALTER TABLE public.hotspot_session ALTER COLUMN voucher_type TYPE character varying(20);
ALTER TABLE public.network_credentials ALTER COLUMN device_type TYPE character varying(255);
ALTER TABLE public.network_credentials ALTER COLUMN profile_name TYPE character varying(255);
ALTER TABLE public.network_credentials ALTER COLUMN username TYPE character varying(255);
ALTER TABLE public.network_device ALTER COLUMN location TYPE character varying(100);
ALTER TABLE public.network_routers ALTER COLUMN authentication_status TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN connection_type TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN discovery_status TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN firmware_version TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN interface_uplink TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN ip_address TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN location TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN mac_address TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN management_ip TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN model TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN name TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN node_status TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN parent_interface TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN router_type TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN serial_number TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN topology_group TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN uplink_router_port TYPE character varying(255);
ALTER TABLE public.network_routers ALTER COLUMN uptime TYPE character varying(255);
ALTER TABLE public.notification_providers ALTER COLUMN from_name TYPE character varying(150);
ALTER TABLE public.otp_tokens ALTER COLUMN otp TYPE character varying(255);
ALTER TABLE public.sys_parameters ALTER COLUMN param_assoc TYPE character varying(255);
ALTER TABLE public.sys_parameters ALTER COLUMN param_cat TYPE character varying(255);
ALTER TABLE public.sys_parameters ALTER COLUMN param_code TYPE character varying(255);
ALTER TABLE public.trigger_payments ALTER COLUMN mpesa_receipt TYPE character varying(100);
ALTER TABLE public.users ALTER COLUMN full_name TYPE character varying(255);

-- 3c. NOT NULL the baseline relaxed.
ALTER TABLE public.api_idempotency_cache ALTER COLUMN response_body DROP NOT NULL;
ALTER TABLE public.api_idempotency_cache ALTER COLUMN response_status DROP NOT NULL;
ALTER TABLE public.asset_item ALTER COLUMN serial_number DROP NOT NULL;

-- 3d. Indexes the baseline has (same definition, any name) that production lacks.
CREATE INDEX IF NOT EXISTS idx_asset_item_company ON public.asset_item USING btree (company_id);
CREATE INDEX IF NOT EXISTS idx_asset_item_data_quality ON public.asset_item USING btree (data_quality);
CREATE UNIQUE INDEX IF NOT EXISTS uq_asset_item_asset_tag_ci ON public.asset_item USING btree (lower(btrim((asset_tag)::text)));
CREATE UNIQUE INDEX IF NOT EXISTS uq_asset_item_serial_number_ci ON public.asset_item USING btree (lower(btrim((serial_number)::text))) WHERE (serial_number IS NOT NULL);
CREATE UNIQUE INDEX IF NOT EXISTS uq_hotspot_session_compensation_payment ON public.hotspot_session USING btree (payment_id) WHERE ((voucher_type)::text = 'COMPENSATION'::text);
CREATE INDEX IF NOT EXISTS idx_network_ip_pool_company ON public.network_ip_pool USING btree (company_id);
CREATE INDEX IF NOT EXISTS idx_orphaned_mpesa_callbacks_unmatched ON public.orphaned_mpesa_callbacks USING btree (payer_phone, received_at) WHERE ((match_state IS NULL) AND (result_code = 0));
CREATE INDEX IF NOT EXISTS idx_trigger_payments_awaiting_provisioning ON public.trigger_payments USING btree (settled_at) WHERE ((issuccessfull = true) AND (provisioned_at IS NULL));
CREATE INDEX IF NOT EXISTS idx_trigger_payments_initiation_unknown ON public.trigger_payments USING btree (datecreated) WHERE (((status)::text = 'INITIATION_UNKNOWN'::text) AND (checkout_request_id IS NULL));
CREATE INDEX IF NOT EXISTS idx_trigger_payments_open_by_mac ON public.trigger_payments USING btree (mac_address, datecreated) WHERE (issuccessfull IS NOT TRUE);
CREATE INDEX IF NOT EXISTS idx_trigger_payments_station_code ON public.trigger_payments USING btree (station_code);
CREATE INDEX IF NOT EXISTS idx_voucher_batches_session_batch_id ON public.voucher_batches USING btree (session_batch_id);

-- 3e. Constraints the baseline has that production lacks. A UNIQUE the data would break is skipped
--     with a NOTICE (never delete rows to make it fit); foreign keys are NOT VALID (old rows not re-checked).
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.asset_item'::regclass AND pg_get_constraintdef(oid) = 'CHECK (((data_quality)::text = ANY (ARRAY[(''VERIFIED''::character varying)::text, (''PLACEHOLDER''::character varying)::text, (''MISSING''::character varying)::text])))') THEN
        ALTER TABLE public.asset_item ADD CONSTRAINT ck_asset_item_data_quality CHECK (((data_quality)::text = ANY (ARRAY[('VERIFIED'::character varying)::text, ('PLACEHOLDER'::character varying)::text, ('MISSING'::character varying)::text])));
    END IF;
EXCEPTION WHEN unique_violation OR check_violation THEN
    RAISE NOTICE 'bridge: % on asset_item skipped, existing rows do not satisfy it', 'ck_asset_item_data_quality';
END $$;
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.expenses'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (created_by_id) REFERENCES users(idxno)') THEN
        ALTER TABLE public.expenses ADD CONSTRAINT fk6fhqcptvy3w1t38qfq4a94h4q FOREIGN KEY (created_by_id) REFERENCES users(idxno) NOT VALID;
    END IF;
EXCEPTION WHEN unique_violation OR check_violation THEN
    RAISE NOTICE 'bridge: % on expenses skipped, existing rows do not satisfy it', 'fk6fhqcptvy3w1t38qfq4a94h4q';
END $$;
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.pppoe_payments'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (subscription_id) REFERENCES pppoe_subscriptions(id)') THEN
        ALTER TABLE public.pppoe_payments ADD CONSTRAINT fkhwlhi4ddn5rk7o94rdmt63dv6 FOREIGN KEY (subscription_id) REFERENCES pppoe_subscriptions(id) NOT VALID;
    END IF;
EXCEPTION WHEN unique_violation OR check_violation THEN
    RAISE NOTICE 'bridge: % on pppoe_payments skipped, existing rows do not satisfy it', 'fkhwlhi4ddn5rk7o94rdmt63dv6';
END $$;

-- 4. radacct.acctinterval: V2026093008 NULLs negative values on open sessions only, then adds a CHECK
--    every row must pass. Closed sessions get the same NULL; the old values are kept here.
CREATE TABLE bridge_radacct_acctinterval_backup AS
    SELECT radacctid, acctinterval FROM radacct WHERE acctinterval IS NOT NULL AND acctinterval <= 0;
UPDATE radacct SET acctinterval = NULL WHERE acctinterval IS NOT NULL AND acctinterval <= 0;
