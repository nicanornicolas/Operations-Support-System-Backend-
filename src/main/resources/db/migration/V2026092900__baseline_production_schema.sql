-- =============================================================================
-- V2026092900: BASELINE — production schema as of 2026-09-28
--
-- Why: the migrations before this one could not build a database (Flyway on an empty
-- database failed at V7: hotspot_session was created by hand, never by a migration),
-- and production had been changed by hand outside Flyway. They are kept, not run, in
-- src/main/resources/db/migration-archive/.
--
-- What: `pg_dump --schema-only --no-owner --no-privileges` of a mirror of production
-- (2026-09-26 backup + every migration run on production since: V2026092503,
-- V2026092601..V2026092632, V2026092701, V2026092803). 96 tables, 1 view, 3 enums,
-- 1 trigger function, extensions pgcrypto and pg_trgm. Rebuilding from this file
-- reproduces production's schema exactly (verified with a full pg_dump diff).
-- The dump's `set_config('search_path', '', false)` is removed: it is session-level and
-- would leak into later migrations in the same Flyway run.
--
-- How it runs:
--   * empty database      -> Flyway runs this file, then everything after it;
--   * existing database   -> spring.flyway.baseline-on-migrate=true with
--     (production/staging)   baseline-version=2026092900 records a baseline marker
--                            instead of running it (rename the old
--                            flyway_schema_history to flyway_schema_history_legacy first).
--
-- Never edit this file. Schema changes go in new migrations after V2026092903.
-- Structure only: reference data (roles, menus, chart of accounts, ...) follows in its
-- own migration.
-- =============================================================================

--
-- PostgreSQL database dump
--


-- Dumped from database version 16.14
-- Dumped by pg_dump version 16.14

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Name: pg_trgm; Type: EXTENSION; Schema: -; Owner: -
--

CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public;


--
-- Name: pgcrypto; Type: EXTENSION; Schema: -; Owner: -
--

CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA public;


--
-- Name: asset_item_status; Type: TYPE; Schema: public; Owner: -
--

CREATE TYPE public.asset_item_status AS ENUM (
    'IN_STOCK',
    'INSTALLED',
    'RETURNED',
    'DAMAGED',
    'SOLD',
    'RMA'
);


--
-- Name: asset_item_type; Type: TYPE; Schema: public; Owner: -
--

CREATE TYPE public.asset_item_type AS ENUM (
    'ROUTER',
    'SWITCH',
    'CPE_MODEM',
    'ONU',
    'ANTENNA',
    'SMART_TV',
    'WIFI_AP',
    'CABLE'
);


--
-- Name: network_ip_pool_service_type; Type: TYPE; Schema: public; Owner: -
--

CREATE TYPE public.network_ip_pool_service_type AS ENUM (
    'HOTSPOT',
    'PPPOE_WAN',
    'WIREGUARD',
    'TV',
    'LOOPBACK'
);


--
-- Name: trg_sync_network_routers_vpn_ip(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION public.trg_sync_network_routers_vpn_ip() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.vpn_ip IS NULL OR TRIM(NEW.vpn_ip) = '' THEN
        NEW.vpn_ip := BTRIM(NEW.ip_address);
    END IF;
    RETURN NEW;
END;
$$;


SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: access_services; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.access_services (
    idxno bigint NOT NULL,
    service_name character varying(50),
    service_type character varying(20),
    router_id bigint,
    interface_name character varying(50),
    ip_pool character varying(50),
    profile_name character varying(50),
    status boolean DEFAULT true
);


--
-- Name: access_services_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.access_services_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: access_services_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.access_services_idxno_seq OWNED BY public.access_services.idxno;


--
-- Name: account_postings; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.account_postings (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    account_code character varying(40) NOT NULL,
    source_type character varying(40) NOT NULL,
    source_id uuid NOT NULL,
    amount numeric(19,2) NOT NULL,
    currency character varying(10) DEFAULT 'KES'::character varying NOT NULL,
    occurred_at timestamp without time zone NOT NULL,
    memo text,
    created_at timestamp without time zone DEFAULT now() NOT NULL,
    company_id character varying(50),
    region_id bigint,
    location_id bigint,
    station_id bigint,
    router_id bigint,
    investor_id uuid,
    service_type character varying(20) DEFAULT 'GENERIC'::character varying,
    package_id bigint,
    customer_id bigint,
    transaction_id uuid,
    pppoe_package_id uuid
);


--
-- Name: accounts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.accounts (
    idxno bigint NOT NULL,
    account_code character varying(20) NOT NULL,
    account_name character varying(100) NOT NULL,
    account_type character varying(30) NOT NULL,
    is_system boolean DEFAULT true,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: accounts_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.accounts_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: accounts_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.accounts_idxno_seq OWNED BY public.accounts.idxno;


--
-- Name: api_idempotency_cache; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.api_idempotency_cache (
    cache_id bigint NOT NULL,
    idempotency_key character varying(120) NOT NULL,
    principal_name character varying(160) NOT NULL,
    endpoint character varying(220) NOT NULL,
    request_hash character varying(128) NOT NULL,
    response_status integer,
    response_body text,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    body_hash character varying(64)
);


--
-- Name: api_idempotency_cache_cache_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.api_idempotency_cache_cache_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: api_idempotency_cache_cache_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.api_idempotency_cache_cache_id_seq OWNED BY public.api_idempotency_cache.cache_id;


--
-- Name: apiuser; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.apiuser (
    idxno bigint NOT NULL,
    username character varying(255) NOT NULL,
    email character varying(255) NOT NULL,
    loginattempts integer DEFAULT 0 NOT NULL,
    accesstime timestamp without time zone,
    locked boolean DEFAULT false NOT NULL,
    loginpassword character varying(255) NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    phonenumber character varying(255)
);


--
-- Name: apiuser_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.apiuser_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: apiuser_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.apiuser_idxno_seq OWNED BY public.apiuser.idxno;


--
-- Name: app_settings; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.app_settings (
    key character varying(100) NOT NULL,
    value text,
    value_type character varying(20) DEFAULT 'STRING'::character varying NOT NULL,
    is_secret boolean DEFAULT false NOT NULL,
    description text,
    updated_by character varying(100),
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: asset_item; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.asset_item (
    asset_id bigint NOT NULL,
    asset_tag character varying(100) NOT NULL,
    asset_type public.asset_item_type NOT NULL,
    model character varying(120),
    serial_number character varying(160),
    cost_price numeric(19,2) DEFAULT 0 NOT NULL,
    paid_so_far numeric(19,2) DEFAULT 0 NOT NULL,
    status public.asset_item_status DEFAULT 'IN_STOCK'::public.asset_item_status NOT NULL,
    acquired_at date,
    company_id character varying(50),
    station_id character varying(50),
    assigned_to_user_idxno bigint,
    linked_network_device_id bigint,
    linked_network_router_idxno bigint,
    linked_customer_device_id bigint,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    data_quality character varying(20) DEFAULT 'VERIFIED'::character varying NOT NULL,
    installed_at timestamp without time zone,
    CONSTRAINT ck_asset_item_data_quality CHECK (((data_quality)::text = ANY ((ARRAY['VERIFIED'::character varying, 'PLACEHOLDER'::character varying, 'MISSING'::character varying])::text[])))
);


--
-- Name: asset_item_asset_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.asset_item_asset_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: asset_item_asset_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.asset_item_asset_id_seq OWNED BY public.asset_item.asset_id;


--
-- Name: asset_item_history; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.asset_item_history (
    history_id bigint NOT NULL,
    asset_id bigint NOT NULL,
    action character varying(40) NOT NULL,
    status public.asset_item_status,
    snapshot jsonb NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    operator_username character varying(100),
    change_types text[],
    changes jsonb,
    reason character varying(500)
);


--
-- Name: asset_item_history_history_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.asset_item_history_history_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: asset_item_history_history_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.asset_item_history_history_id_seq OWNED BY public.asset_item_history.history_id;


--
-- Name: audit_log; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.audit_log (
    idxno bigint NOT NULL,
    username character varying(100) NOT NULL,
    module character varying(100),
    sub_module character varying(100),
    action_description text,
    action character varying(10),
    access_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    access_to character varying(255),
    station_id character varying(50),
    company_id character varying(50)
);


--
-- Name: audit_log_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.audit_log_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: audit_log_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.audit_log_idxno_seq OWNED BY public.audit_log.idxno;


--
-- Name: chart_of_accounts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.chart_of_accounts (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(40) NOT NULL,
    name character varying(120) NOT NULL,
    type character varying(20) NOT NULL,
    parent_code character varying(40),
    is_active boolean DEFAULT true,
    created_at timestamp without time zone DEFAULT now() NOT NULL,
    CONSTRAINT chart_of_accounts_type_check CHECK (((type)::text = ANY (ARRAY[('ASSET'::character varying)::text, ('LIABILITY'::character varying)::text, ('EQUITY'::character varying)::text, ('INCOME'::character varying)::text, ('EXPENSE'::character varying)::text])))
);


--
-- Name: companies; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.companies (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(50) NOT NULL,
    name character varying(120) NOT NULL,
    alias character varying(30) NOT NULL,
    contact_email character varying(100),
    contact_phone character varying(30),
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone,
    subdomain character varying(50),
    custom_domain character varying(120),
    custom_domain_verified boolean DEFAULT false,
    primary_color character varying(10) DEFAULT '#f59e0b'::character varying,
    secondary_color character varying(10) DEFAULT '#18181b'::character varying,
    logo_url text,
    support_phone character varying(30),
    support_email character varying(100)
);


--
-- Name: customer_devices; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.customer_devices (
    idxno bigint NOT NULL,
    customer_idxno bigint NOT NULL,
    mac_address character varying(17) NOT NULL,
    device_name character varying(100) NOT NULL,
    status character varying(50) DEFAULT 'ACTIVE'::character varying NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    service_type character varying(20) DEFAULT 'HOTSPOT'::character varying,
    package_id bigint,
    CONSTRAINT ck_customer_devices_mac_address CHECK (((mac_address)::text ~ '^[0-9A-F]{2}(:[0-9A-F]{2}){5}$'::text)),
    CONSTRAINT ck_customer_devices_status CHECK (((status)::text = ANY (ARRAY[('ACTIVE'::character varying)::text, ('DISABLED'::character varying)::text])))
);


--
-- Name: customer_devices_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.customer_devices_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: customer_devices_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.customer_devices_idxno_seq OWNED BY public.customer_devices.idxno;


--
-- Name: customer_notes; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.customer_notes (
    id bigint NOT NULL,
    customer_idxno bigint,
    company_id character varying(50) NOT NULL,
    author_username character varying(100) NOT NULL,
    note text NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: customer_notes_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.customer_notes_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: customer_notes_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.customer_notes_id_seq OWNED BY public.customer_notes.id;


--
-- Name: customer_subscriptions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.customer_subscriptions (
    idxno bigint NOT NULL,
    customer_id bigint,
    router_id bigint,
    service_id bigint,
    package_id bigint,
    username character varying(50),
    password text,
    start_date timestamp without time zone,
    expiry_date timestamp without time zone,
    status character varying(20)
);


--
-- Name: customer_subscriptions_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.customer_subscriptions_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: customer_subscriptions_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.customer_subscriptions_idxno_seq OWNED BY public.customer_subscriptions.idxno;


--
-- Name: customers; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.customers (
    idxno bigint NOT NULL,
    username character varying(50) NOT NULL,
    password character varying(255) NOT NULL,
    firstname character varying(50) NOT NULL,
    lname character varying(50) NOT NULL,
    full_name character varying(150) GENERATED ALWAYS AS (TRIM(BOTH FROM (((firstname)::text || ' '::text) || (lname)::text))) STORED,
    email character varying(100),
    phone_number character varying(20),
    is_active boolean DEFAULT true,
    datecreated timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    acno character varying(100),
    accesspoint character varying(50),
    ip character varying(255) NOT NULL,
    package character varying(255) NOT NULL,
    custtype character varying(50) NOT NULL,
    issub_active boolean DEFAULT true,
    can_login boolean DEFAULT true,
    role character varying(20) NOT NULL,
    lastactivedate timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    role_id character varying(50),
    station_id character varying(50),
    company_id character varying(50),
    "fullName" character varying(150),
    customer_id uuid DEFAULT gen_random_uuid() NOT NULL
);


--
-- Name: customers_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.customers_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: customers_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.customers_idxno_seq OWNED BY public.customers.idxno;


--
-- Name: device_mac_history; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.device_mac_history (
    id bigint NOT NULL,
    phone_number character varying(20) NOT NULL,
    mac_address character varying(50) NOT NULL,
    device_name character varying(100),
    device_type character varying(20) DEFAULT 'WIFI'::character varying,
    last_used_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    times_used integer DEFAULT 1,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: device_mac_history_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.device_mac_history_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: device_mac_history_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.device_mac_history_id_seq OWNED BY public.device_mac_history.id;


--
-- Name: device_ports; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.device_ports (
    idxno bigint NOT NULL,
    device_id bigint NOT NULL,
    port_name character varying(50) NOT NULL,
    port_type character varying(50),
    port_number integer,
    vlan_id integer,
    max_capacity integer,
    current_usage integer DEFAULT 0,
    port_status boolean DEFAULT true,
    speed character varying(50),
    description text,
    connected_device_id bigint,
    date_added timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: device_ports_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.device_ports_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: device_ports_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.device_ports_idxno_seq OWNED BY public.device_ports.idxno;


--
-- Name: expenses; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.expenses (
    idxno bigint NOT NULL,
    expense_type character varying(100) DEFAULT 'OTHER'::character varying NOT NULL,
    category character varying(30),
    amount numeric(19,2) NOT NULL,
    currency character varying(10) DEFAULT 'KES'::character varying NOT NULL,
    tax_amount numeric(12,2) DEFAULT 0,
    payment_method character varying(50) DEFAULT 'CASH'::character varying NOT NULL,
    reference_number character varying(100),
    vendor_name character varying(150),
    vendor_contact character varying(50),
    expense_date date NOT NULL,
    recorded_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    receipt_url text,
    receipt_file_name character varying(255),
    status character varying(30) DEFAULT 'PENDING'::character varying NOT NULL,
    approved_by character varying(50),
    approved_at timestamp without time zone,
    description character varying(255),
    created_by character varying(50),
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    station_id character varying(50),
    company_id character varying(50),
    id uuid DEFAULT gen_random_uuid(),
    created_by_id bigint,
    tax numeric(19,2) DEFAULT 0 NOT NULL,
    expense_number character varying(50),
    recorded_by_username character varying(100)
);


--
-- Name: expenses_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.expenses_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: expenses_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.expenses_idxno_seq OWNED BY public.expenses.idxno;


--
-- Name: hotspot_billing_events; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.hotspot_billing_events (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    voucher_code character varying(20),
    session_id bigint,
    event_type character varying(20) NOT NULL,
    total_bytes_in bigint,
    total_bytes_out bigint,
    total_seconds bigint,
    amount numeric(10,2),
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: hotspot_new_sessions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.hotspot_new_sessions (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    voucher_code character varying(20) NOT NULL,
    mac_address character varying(50),
    ip_address character varying(50),
    started_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    expires_at timestamp without time zone NOT NULL,
    status character varying(20) DEFAULT 'ACTIVE'::character varying,
    device_id bigint,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: hotspot_packages; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.hotspot_packages (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    name character varying(150) NOT NULL,
    price numeric(10,2) NOT NULL,
    duration_hours integer NOT NULL,
    speed_profile character varying(100) NOT NULL,
    no_of_users integer DEFAULT 1 NOT NULL,
    is_active boolean DEFAULT true,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: hotspot_session; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.hotspot_session (
    id bigint NOT NULL,
    device_id bigint NOT NULL,
    mac_address character varying(50) NOT NULL,
    ip_address character varying(50),
    client_phone character varying(20) NOT NULL,
    payer_phone character varying(20) NOT NULL,
    mpesa_reference character varying(100),
    amount_paid numeric(10,2),
    package_id bigint,
    package_name character varying(100),
    bandwidth_profile character varying(100),
    duration_hours integer,
    session_status character varying(20) DEFAULT 'PENDING'::character varying NOT NULL,
    started_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    expires_at timestamp without time zone,
    ended_at timestamp without time zone,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    voucher_code character varying(20),
    session_timeout bigint,
    station_id character varying(50),
    company_id character varying(50),
    concurrent_user_limit integer DEFAULT 1,
    data_uploaded_bytes bigint DEFAULT 0 NOT NULL,
    data_downloaded_bytes bigint DEFAULT 0 NOT NULL,
    payment_id uuid,
    redeemed_at timestamp with time zone,
    voucher_batch_id character varying(50),
    voucher_type character varying(20) DEFAULT 'PAID'::character varying NOT NULL,
    device_locked boolean DEFAULT false NOT NULL
);


--
-- Name: hotspot_session_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.hotspot_session_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: hotspot_session_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.hotspot_session_id_seq OWNED BY public.hotspot_session.id;


--
-- Name: hotspot_vouchers; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.hotspot_vouchers (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(20) NOT NULL,
    package_id uuid,
    amount_paid numeric(10,2) NOT NULL,
    mpesa_reference character varying(100),
    is_used boolean DEFAULT false,
    used_at timestamp without time zone,
    expires_at timestamp without time zone,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    no_of_users integer DEFAULT 1 NOT NULL
);


--
-- Name: internet_package; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.internet_package (
    id bigint NOT NULL,
    name character varying(100) NOT NULL,
    description text,
    price numeric(10,2) NOT NULL,
    duration_hours integer NOT NULL,
    bandwidth_profile character varying(100) NOT NULL,
    package_type character varying(20) DEFAULT 'WIFI'::character varying,
    active boolean DEFAULT true,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: internet_package_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.internet_package_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: internet_package_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.internet_package_id_seq OWNED BY public.internet_package.id;


--
-- Name: internet_packages; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.internet_packages (
    idxno bigint NOT NULL,
    package_name character varying(100) NOT NULL,
    speed_download integer,
    speed_upload integer,
    price numeric(10,2),
    validity_days integer,
    service_type character varying(20),
    device_type character varying(50),
    mikrotik_profile character varying(50),
    enable_burst boolean DEFAULT false,
    rate_limit character varying(50),
    burst_limit character varying(50),
    burst_threshold character varying(50),
    burst_time character varying(50),
    priority integer DEFAULT 8,
    date_created timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    devices integer
);


--
-- Name: internet_packages_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.internet_packages_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: internet_packages_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.internet_packages_idxno_seq OWNED BY public.internet_packages.idxno;


--
-- Name: investor_agreements; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.investor_agreements (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    agreement_code character varying(50) NOT NULL,
    company_id uuid NOT NULL,
    investor_id uuid NOT NULL,
    name character varying(120) NOT NULL,
    effective_start_date date NOT NULL,
    effective_end_date date,
    status character varying(20) DEFAULT 'ACTIVE'::character varying NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: investor_billing_snapshots; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.investor_billing_snapshots (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    snapshot_number character varying(50) NOT NULL,
    company_id uuid NOT NULL,
    investor_id uuid NOT NULL,
    period_year_month character varying(7) NOT NULL,
    hotspot_gross_revenue numeric(19,2) DEFAULT 0.00 NOT NULL,
    hotspot_maintenance_fee numeric(19,2) DEFAULT 0.00 NOT NULL,
    active_pppoe_subscribers integer DEFAULT 0 NOT NULL,
    pppoe_maintenance_fee numeric(19,2) DEFAULT 0.00 NOT NULL,
    total_maintenance_due numeric(19,2) DEFAULT 0.00 NOT NULL,
    status character varying(20) DEFAULT 'DRAFT'::character varying NOT NULL,
    finalized_at timestamp without time zone,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: investor_portal_sessions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.investor_portal_sessions (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    investor_id bigint NOT NULL,
    token character varying(512) NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp without time zone NOT NULL
);


--
-- Name: invoices; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: invoices_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.invoices_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: invoices_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.invoices_id_seq OWNED BY public.invoices.id;


--
-- Name: jwt_blacklist; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.jwt_blacklist (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    token character varying(512) NOT NULL,
    username character varying(100) NOT NULL,
    expires_at timestamp without time zone NOT NULL,
    blacklisted_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: ledger_entries; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ledger_entries (
    idxno bigint NOT NULL,
    account_id bigint NOT NULL,
    reference_id bigint,
    reference_table character varying(50),
    debit_amount numeric(12,2) DEFAULT 0,
    credit_amount numeric(12,2) DEFAULT 0,
    entry_date timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: ledger_entries_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.ledger_entries_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: ledger_entries_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.ledger_entries_idxno_seq OWNED BY public.ledger_entries.idxno;


--
-- Name: locations; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.locations (
    idxno bigint NOT NULL,
    region_idxno bigint NOT NULL,
    name character varying(150) NOT NULL,
    latitude numeric(10,6),
    longitude numeric(10,6),
    is_active boolean DEFAULT true,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
    company_id character varying(50)
);


--
-- Name: locations_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.locations_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: locations_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.locations_idxno_seq OWNED BY public.locations.idxno;


--
-- Name: menu_items; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.menu_items (
    idxno bigint NOT NULL,
    parent_id bigint,
    label character varying(100) NOT NULL,
    route character varying(255),
    icon character varying(100),
    sort_order integer DEFAULT 0,
    is_active boolean DEFAULT true,
    created_at timestamp with time zone DEFAULT now(),
    menu_id character varying(100)
);


--
-- Name: menu_items_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.menu_items_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: menu_items_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.menu_items_idxno_seq OWNED BY public.menu_items.idxno;


--
-- Name: mikrotik_command_templates; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.mikrotik_command_templates (
    idxno bigint NOT NULL,
    command_name character varying(100),
    service_type character varying(20),
    command_script text,
    requires_profile boolean DEFAULT false,
    requires_queue boolean DEFAULT false,
    is_active boolean DEFAULT true,
    date_added timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: mikrotik_command_templates_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.mikrotik_command_templates_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: mikrotik_command_templates_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.mikrotik_command_templates_idxno_seq OWNED BY public.mikrotik_command_templates.idxno;


--
-- Name: mikrotik_routers; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.mikrotik_routers (
    idxno bigint NOT NULL,
    name character varying(100) NOT NULL,
    ip_address inet NOT NULL,
    mac_address character varying(50),
    api_port integer DEFAULT 8728,
    api_username character varying(50),
    api_password text,
    location character varying(100),
    online_status boolean DEFAULT false,
    last_online timestamp without time zone,
    cpu_usage numeric(5,2),
    memory_usage numeric(5,2),
    routeros_version character varying(50),
    board_name character varying(100),
    capacity integer,
    current_sessions integer DEFAULT 0,
    is_connected boolean DEFAULT false,
    date_added timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: mikrotik_routers_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.mikrotik_routers_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: mikrotik_routers_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.mikrotik_routers_idxno_seq OWNED BY public.mikrotik_routers.idxno;


--
-- Name: mpesa_reconciliation_entry; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.mpesa_reconciliation_entry (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    reconciliation_date date NOT NULL,
    receipt_no character varying(100) NOT NULL,
    checkout_request_id character varying(100),
    amount numeric(19,2) NOT NULL,
    transaction_date timestamp without time zone,
    safaricom_exists boolean DEFAULT false NOT NULL,
    pppoe_exists boolean DEFAULT false NOT NULL,
    hotspot_exists boolean DEFAULT false NOT NULL,
    outcome character varying(30) NOT NULL,
    resolved boolean DEFAULT false NOT NULL,
    resolution_notes text,
    created_at timestamp without time zone DEFAULT now() NOT NULL,
    updated_at timestamp without time zone,
    phone_number character varying(30),
    customer_name character varying(120),
    service_type character varying(20),
    CONSTRAINT mpesa_reconciliation_entry_outcome_check CHECK (((outcome)::text = ANY (ARRAY[('MATCHED'::character varying)::text, ('UNMATCHED_IN_IBS'::character varying)::text, ('UNMATCHED_IN_DARAJA'::character varying)::text, ('AMBIGUOUS'::character varying)::text])))
);


--
-- Name: mpesa_transaction_status_audit; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.mpesa_transaction_status_audit (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    receipt_no character varying(100),
    checkout_request_id character varying(100),
    status_source character varying(50) NOT NULL,
    raw_payload jsonb NOT NULL,
    created_at timestamp without time zone DEFAULT now() NOT NULL
);


--
-- Name: nas; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.nas (
    id integer NOT NULL,
    nasname text NOT NULL,
    shortname text NOT NULL,
    type text DEFAULT 'other'::text NOT NULL,
    ports integer,
    secret text NOT NULL,
    server text,
    community text,
    description text
);


--
-- Name: nas_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.nas_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: nas_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.nas_id_seq OWNED BY public.nas.id;


--
-- Name: nasreload; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.nasreload (
    nasipaddress inet NOT NULL,
    reloadtime timestamp with time zone NOT NULL
);


--
-- Name: net_packages_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.net_packages_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: net_packages; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.net_packages (
    idxno bigint DEFAULT nextval('public.net_packages_idxno_seq'::regclass) NOT NULL,
    package_name character varying(150) NOT NULL,
    price numeric(10,2) NOT NULL,
    package_category character varying(50),
    validity_type character varying(20),
    validity_value integer,
    bandwidth_type character varying(50),
    active_status boolean DEFAULT true,
    speed_download integer,
    speed_upload integer,
    enable_burst boolean DEFAULT false,
    rate_limit character varying(50),
    burst_limit character varying(50),
    burst_threshold character varying(50),
    burst_time character varying(50),
    date_created timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    created_by character varying(100),
    approved_by character varying(100),
    is_approved boolean DEFAULT false,
    max_devices integer DEFAULT 1,
    idle_timeout_seconds integer,
    acct_interim_interval_seconds integer DEFAULT 300,
    data_cap_mb bigint,
    login_time_window character varying(100),
    service_type character varying(20) DEFAULT 'HOTSPOT'::character varying,
    company_id character varying(50),
    CONSTRAINT chk_net_packages_service_type CHECK (((service_type)::text = ANY (ARRAY[('HOTSPOT'::character varying)::text, ('TV'::character varying)::text, ('PPPOE'::character varying)::text, ('ENTERPRISE'::character varying)::text, ('GENERIC'::character varying)::text])))
);


--
-- Name: network_credentials; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.network_credentials (
    id bigint NOT NULL,
    profile_name character varying(255),
    username character varying(255),
    password_encrypted character varying(255),
    api_port integer DEFAULT 8728,
    ssh_port integer DEFAULT 22,
    device_type character varying(255),
    active boolean DEFAULT true
);


--
-- Name: network_credentials_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.network_credentials_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: network_credentials_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.network_credentials_id_seq OWNED BY public.network_credentials.id;


--
-- Name: network_device; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.network_device (
    id bigint NOT NULL,
    name character varying(100) NOT NULL,
    ip_address character varying(100) NOT NULL,
    port integer DEFAULT 8728 NOT NULL,
    username character varying(100) NOT NULL,
    password text NOT NULL,
    location character varying(100),
    active boolean DEFAULT true NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    online boolean DEFAULT false NOT NULL,
    last_checked_at timestamp without time zone,
    device_type character varying(20),
    snmp_community character varying(100),
    snmp_version character varying(10) DEFAULT 'v2c'::character varying,
    site character varying(100),
    region character varying(100),
    last_seen_at timestamp without time zone,
    cpu_load character varying(10),
    uptime character varying(50),
    max_sessions integer,
    current_sessions integer DEFAULT 0,
    description text,
    vpn_ip character varying(50),
    wireguard_public_key character varying(100),
    wireguard_status character varying(20),
    hotspot_subnet character varying(20),
    jsonrecord jsonb,
    last_status_update timestamp without time zone,
    station_id character varying(50),
    company_id character varying(50),
    api_authenticated boolean DEFAULT false NOT NULL,
    health_detail character varying(255),
    hotspot_enabled boolean DEFAULT false,
    pppoe_enabled boolean DEFAULT false,
    coa_secret character varying(255),
    lan_if_index integer,
    lan_rx_mbps numeric(10,2) DEFAULT 0.00,
    lan_tx_mbps numeric(10,2) DEFAULT 0.00,
    wan_if_index integer,
    wan_rx_mbps numeric(10,2) DEFAULT 0.00,
    wan_tx_mbps numeric(10,2) DEFAULT 0.00,
    router_role character varying(50),
    sub_location character varying(50),
    suffix_letter character varying(1),
    arp_discovery_enabled boolean DEFAULT false NOT NULL,
    winbox_tunnel_port integer,
    webfig_proxy_enabled boolean DEFAULT false,
    tunnel_authorized_ip character varying(45),
    tunnel_allocated_at timestamp with time zone,
    tunnel_expires_at timestamp with time zone
);


--
-- Name: network_device_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.network_device_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: network_device_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.network_device_id_seq OWNED BY public.network_device.id;


--
-- Name: network_devices; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.network_devices (
    idxno bigint NOT NULL,
    device_name character varying(100) NOT NULL,
    device_type character varying(50),
    ip_address inet,
    mac_address character varying(50),
    model character varying(100),
    vendor character varying(100),
    serial_number character varying(100),
    location character varying(150),
    status boolean DEFAULT false,
    last_online timestamp without time zone,
    firmware_version character varying(50),
    capacity integer,
    current_load integer DEFAULT 0,
    connection_type character varying(50),
    uplink_device_type character varying(50),
    uplink_device_id bigint,
    monitoring_enabled boolean DEFAULT true,
    latitude numeric(10,6),
    longitude numeric(10,6),
    installation_date timestamp without time zone,
    last_maintenance timestamp without time zone,
    notes text,
    date_added timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: network_devices_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.network_devices_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: network_devices_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.network_devices_idxno_seq OWNED BY public.network_devices.idxno;


--
-- Name: network_ip_pool; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.network_ip_pool (
    pool_id bigint NOT NULL,
    pool_name character varying(120) NOT NULL,
    subnet cidr NOT NULL,
    gateway inet,
    service_type public.network_ip_pool_service_type NOT NULL,
    network_device_id bigint,
    total_ips integer DEFAULT 0 NOT NULL,
    used_ips integer DEFAULT 0 NOT NULL,
    last_probed_at timestamp with time zone,
    company_id character varying(50)
);


--
-- Name: network_ip_pool_pool_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.network_ip_pool_pool_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: network_ip_pool_pool_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.network_ip_pool_pool_id_seq OWNED BY public.network_ip_pool.pool_id;


--
-- Name: network_outages; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.network_outages (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    router_idxno bigint NOT NULL,
    station_id character varying(50),
    started_at timestamp without time zone NOT NULL,
    resolved_at timestamp without time zone,
    status character varying(20) DEFAULT 'SCHEDULED'::character varying NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    company_id character varying(50),
    policy character varying(30),
    reason character varying(500),
    updated_at timestamp without time zone
);


--
-- Name: network_routers; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.network_routers (
    idxno bigint NOT NULL,
    name character varying(255) NOT NULL,
    ip_address character varying(255) NOT NULL,
    mac_address character varying(255),
    router_type character varying(255),
    location character varying(255),
    status boolean DEFAULT false,
    last_online timestamp without time zone,
    uptime character varying(255),
    firmware_version character varying(255),
    model character varying(255),
    serial_number character varying(255),
    capacity integer,
    current_load integer DEFAULT 0,
    parent_mikrotik_id bigint,
    connection_type character varying(255),
    interface_uplink character varying(255),
    latitude numeric(10,6),
    longitude numeric(10,6),
    installation_date timestamp without time zone,
    last_maintenance timestamp without time zone,
    notes text,
    date_added timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    parent_router_id bigint,
    hierarchy_level integer DEFAULT 0,
    root_router_id bigint,
    path text,
    uplink_router_port character varying(255),
    downstream_count integer DEFAULT 0,
    is_gateway boolean DEFAULT false,
    management_ip character varying(255),
    management_vlan integer,
    last_discovered_at timestamp without time zone,
    discovery_status character varying(255) DEFAULT 'PENDING'::character varying,
    authentication_status character varying(255) DEFAULT 'UNKNOWN'::character varying,
    api_port integer DEFAULT 8728,
    ssh_port integer DEFAULT 22,
    snmp_enabled boolean DEFAULT false,
    wireguard_enabled boolean DEFAULT false,
    parent_interface character varying(255),
    topology_group character varying(255),
    node_status character varying(255) DEFAULT 'ONLINE'::character varying,
    auto_discovered boolean DEFAULT true,
    credential_id bigint,
    station_idxno bigint,
    vpn_ip character varying(50),
    wireguard_public_key character varying(100),
    router_username character varying(100),
    router_password text,
    hotspot_enabled boolean DEFAULT false,
    pppoe_enabled boolean DEFAULT false,
    free_internet boolean DEFAULT false,
    monitoring_enabled boolean DEFAULT false,
    router_role character varying(50),
    sub_location character varying(50),
    suffix_letter character varying(1),
    company_id character varying(50),
    cpe_mac_address character varying(20),
    bound_pppoe_username character varying(100),
    bound_customer_id uuid
);


--
-- Name: network_routers_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.network_routers_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: network_routers_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.network_routers_idxno_seq OWNED BY public.network_routers.idxno;


--
-- Name: notification_campaigns; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.notification_campaigns (
    idxno bigint NOT NULL,
    channel character varying(20) NOT NULL,
    campaign_name character varying(150),
    template_code character varying(50),
    custom_message text,
    target_group character varying(100),
    status character varying(30) DEFAULT 'PENDING'::character varying,
    scheduled_at timestamp without time zone,
    created_by character varying(50),
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: notification_campaigns_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.notification_campaigns_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: notification_campaigns_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.notification_campaigns_idxno_seq OWNED BY public.notification_campaigns.idxno;


--
-- Name: notification_logs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.notification_logs (
    idxno bigint NOT NULL,
    channel character varying(20) NOT NULL,
    recipient character varying(150) NOT NULL,
    template_code character varying(50),
    message_body text,
    status character varying(30) DEFAULT 'PENDING'::character varying,
    provider_response text,
    sent_at timestamp without time zone,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: notification_logs_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.notification_logs_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: notification_logs_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.notification_logs_idxno_seq OWNED BY public.notification_logs.idxno;


--
-- Name: notification_providers; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.notification_providers (
    idxno bigint NOT NULL,
    channel character varying(20) NOT NULL,
    provider_name character varying(100) NOT NULL,
    api_url text,
    api_key text,
    api_secret text,
    sender_id character varying(100),
    from_email character varying(150),
    from_name character varying(150),
    is_active boolean DEFAULT true,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: notification_providers_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.notification_providers_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: notification_providers_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.notification_providers_idxno_seq OWNED BY public.notification_providers.idxno;


--
-- Name: notification_templates; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.notification_templates (
    idxno bigint NOT NULL,
    channel character varying(20) NOT NULL,
    template_code character varying(50) NOT NULL,
    template_name character varying(100),
    subject character varying(255),
    body text NOT NULL,
    is_active boolean DEFAULT true,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: notification_templates_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.notification_templates_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: notification_templates_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.notification_templates_idxno_seq OWNED BY public.notification_templates.idxno;


--
-- Name: orphaned_mpesa_callbacks; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.orphaned_mpesa_callbacks (
    id bigint NOT NULL,
    checkout_request_id character varying(100) NOT NULL,
    result_code integer,
    result_desc character varying(500),
    received_at timestamp without time zone NOT NULL,
    payer_phone character varying(20),
    amount numeric(19,2),
    mpesa_receipt character varying(100),
    match_state character varying(20),
    matched_payment_id uuid
);


--
-- Name: orphaned_mpesa_callbacks_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.orphaned_mpesa_callbacks_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: orphaned_mpesa_callbacks_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.orphaned_mpesa_callbacks_id_seq OWNED BY public.orphaned_mpesa_callbacks.id;


--
-- Name: otp_tokens; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.otp_tokens (
    id bigint NOT NULL,
    email character varying(255) NOT NULL,
    otp character varying(255) NOT NULL,
    expires_at timestamp without time zone NOT NULL,
    used boolean DEFAULT false NOT NULL,
    created_at timestamp without time zone NOT NULL
);


--
-- Name: otp_tokens_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.otp_tokens_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: otp_tokens_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.otp_tokens_id_seq OWNED BY public.otp_tokens.id;


--
-- Name: payment_accounts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.payment_accounts (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    company_id uuid NOT NULL,
    provider character varying(30) NOT NULL,
    account_type character varying(30) NOT NULL,
    short_code character varying(50) NOT NULL,
    account_reference character varying(100),
    encrypted_consumer_key character varying(512),
    encrypted_consumer_secret character varying(512),
    encrypted_passkey character varying(512),
    is_default boolean DEFAULT false NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone,
    CONSTRAINT chk_paybill_no_till_reference CHECK ((((account_type)::text <> 'PAYBILL'::text) OR (account_reference IS NULL))),
    CONSTRAINT chk_payment_account_type CHECK (((account_type)::text = ANY (ARRAY[('PAYBILL'::character varying)::text, ('TILL'::character varying)::text, ('BANK'::character varying)::text])))
);


--
-- Name: payment_gateway_events; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.payment_gateway_events (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    provider character varying(30) DEFAULT 'MPESA'::character varying NOT NULL,
    merchant_request_id character varying(100),
    checkout_request_id character varying(100),
    result_code integer,
    result_description text,
    receipt_number character varying(100),
    amount numeric(19,2),
    phone_number character varying(30),
    transaction_date timestamp without time zone,
    raw_payload text NOT NULL,
    received_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: payment_intents; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.payment_intents (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    service_order_id uuid NOT NULL,
    company_id uuid NOT NULL,
    payment_account_id uuid NOT NULL,
    merchant_request_id character varying(100),
    checkout_request_id character varying(100),
    amount numeric(19,2) NOT NULL,
    currency character varying(10) DEFAULT 'KES'::character varying NOT NULL,
    phone_number character varying(30) NOT NULL,
    provider character varying(30) DEFAULT 'MPESA'::character varying NOT NULL,
    status character varying(30) DEFAULT 'INITIATED'::character varying NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone,
    mac_address character varying(30),
    ip_address character varying(50)
);


--
-- Name: payments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.payments (
    idxno bigint NOT NULL,
    user_id bigint NOT NULL,
    username character varying(100) NOT NULL,
    account_number character varying(50) NOT NULL,
    receipt_number character varying(100) NOT NULL,
    external_reference character varying(100),
    amount numeric(12,2) NOT NULL,
    currency character varying(10) DEFAULT 'KES'::character varying,
    payment_mode character varying(30) NOT NULL,
    phone_number character varying(20),
    package_id bigint,
    package_name character varying(100),
    package_price numeric(12,2),
    is_checked boolean DEFAULT false,
    is_disbursed boolean DEFAULT false,
    status character varying(30) DEFAULT 'PENDING'::character varying,
    paid_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    checked_at timestamp without time zone,
    disbursed_at timestamp without time zone,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    created_by character varying(50),
    checked_by character varying(50),
    raw_payload jsonb
);


--
-- Name: payments_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.payments_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: payments_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.payments_idxno_seq OWNED BY public.payments.idxno;


--
-- Name: pppoe_accounts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.pppoe_accounts (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    customer_id uuid NOT NULL,
    username character varying(100) NOT NULL,
    password_hash character varying(255) NOT NULL,
    router_id uuid,
    status character varying(50) NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone,
    is_active boolean DEFAULT true NOT NULL,
    company_id character varying(50),
    network_device_id bigint,
    router_ip character varying(100) NOT NULL,
    physical_location character varying(255) NOT NULL,
    router_username character varying(100),
    router_password_encrypted text,
    customer_idxno bigint,
    disconnect_attempted_at timestamp without time zone,
    disconnect_confirmed_at timestamp without time zone,
    disconnect_attempt_count integer DEFAULT 0 NOT NULL,
    station_id bigint
);


--
-- Name: pppoe_alert_configs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.pppoe_alert_configs (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    customer_id uuid NOT NULL,
    notify_days integer NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone,
    is_active boolean DEFAULT true NOT NULL,
    customer_idxno bigint
);


--
-- Name: pppoe_packages; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.pppoe_packages (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    name character varying(100) NOT NULL,
    upload_speed bigint NOT NULL,
    download_speed bigint NOT NULL,
    duration_days integer NOT NULL,
    mikrotik_rate_limit character varying(100),
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone,
    is_active boolean DEFAULT true NOT NULL,
    idle_timeout_seconds integer,
    acct_interim_interval_seconds integer DEFAULT 300,
    data_cap_mb bigint,
    login_time_window character varying(100),
    price numeric(19,2),
    max_devices integer DEFAULT 1 NOT NULL
);


--
-- Name: pppoe_payments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.pppoe_payments (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    customer_id uuid NOT NULL,
    mpesa_receipt character varying(100),
    amount numeric(19,2) NOT NULL,
    status character varying(50) NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone,
    is_active boolean DEFAULT true NOT NULL,
    phone_number character varying(20),
    checkout_request_id character varying(100),
    customer_idxno bigint,
    account_id_legacy_bigint bigint,
    subscription_id uuid,
    payment_channel character varying(30) DEFAULT 'Other'::character varying NOT NULL,
    account_id uuid
);


--
-- Name: pppoe_radius_logs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.pppoe_radius_logs (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    username character varying(100) NOT NULL,
    action character varying(50) NOT NULL,
    reason character varying(255),
    "timestamp" timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone,
    is_active boolean DEFAULT true NOT NULL
);


--
-- Name: pppoe_subscriptions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.pppoe_subscriptions (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    customer_id uuid NOT NULL,
    package_id uuid NOT NULL,
    start_date date NOT NULL,
    expiry_date date NOT NULL,
    status character varying(50) NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone,
    is_active boolean DEFAULT true NOT NULL,
    customer_idxno bigint,
    account_id uuid
);


--
-- Name: provisioning_sessions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.provisioning_sessions (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    session_token_id character varying(100) NOT NULL,
    device_id bigint NOT NULL,
    company_id character varying(50) NOT NULL,
    status character varying(30) DEFAULT 'PENDING'::character varying NOT NULL,
    bootstrap_origin character varying(255) NOT NULL,
    wireguard_public_key character varying(100),
    encrypted_wireguard_private_key text,
    vpn_ip character varying(50) NOT NULL,
    expires_at timestamp without time zone NOT NULL,
    delivered_at timestamp without time zone,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone
);


--
-- Name: radacct; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.radacct (
    radacctid bigint NOT NULL,
    acctsessionid character varying(64) NOT NULL,
    acctuniqueid character varying(64) NOT NULL,
    username character varying(64),
    realm character varying(64),
    nasipaddress character varying(15) NOT NULL,
    nasportid character varying(128),
    nasporttype character varying(64),
    acctstarttime timestamp without time zone,
    acctupdatetime timestamp without time zone,
    acctstoptime timestamp without time zone,
    acctinterval integer,
    acctsessiontime bigint,
    acctauthentic character varying(32),
    connectinfo_start character varying(50),
    connectinfo_stop character varying(50),
    acctinputoctets bigint,
    acctoutputoctets bigint,
    calledstationid character varying(128),
    callingstationid character varying(64),
    acctterminatecause character varying(64),
    servicetype character varying(64),
    framedprotocol character varying(64),
    framedipaddress character varying(15),
    framedipv6address inet,
    framedipv6prefix inet,
    delegatedipv6prefix inet,
    framedinterfaceid character varying(64),
    acctinputgigawords bigint DEFAULT 0,
    acctoutputgigawords bigint DEFAULT 0
);


--
-- Name: radacct_radacctid_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.radacct_radacctid_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: radacct_radacctid_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.radacct_radacctid_seq OWNED BY public.radacct.radacctid;


--
-- Name: radcheck; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.radcheck (
    id integer NOT NULL,
    username character varying(64),
    attribute character varying(64),
    op character varying(2),
    value character varying(253)
);


--
-- Name: radcheck_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.radcheck_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: radcheck_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.radcheck_id_seq OWNED BY public.radcheck.id;


--
-- Name: radgroupcheck; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.radgroupcheck (
    id integer NOT NULL,
    groupname text DEFAULT ''::text NOT NULL,
    attribute text DEFAULT ''::text NOT NULL,
    op character varying(2) DEFAULT '=='::character varying NOT NULL,
    value text DEFAULT ''::text NOT NULL
);


--
-- Name: radgroupcheck_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.radgroupcheck_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: radgroupcheck_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.radgroupcheck_id_seq OWNED BY public.radgroupcheck.id;


--
-- Name: radgroupreply; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.radgroupreply (
    id integer NOT NULL,
    groupname text DEFAULT ''::text NOT NULL,
    attribute text DEFAULT ''::text NOT NULL,
    op character varying(2) DEFAULT '='::character varying NOT NULL,
    value text DEFAULT ''::text NOT NULL
);


--
-- Name: radgroupreply_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.radgroupreply_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: radgroupreply_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.radgroupreply_id_seq OWNED BY public.radgroupreply.id;


--
-- Name: radpostauth; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.radpostauth (
    id bigint NOT NULL,
    username text NOT NULL,
    pass text,
    reply character varying(64),
    calledstationid text,
    callingstationid text,
    authdate timestamp with time zone DEFAULT now() NOT NULL,
    class text
);


--
-- Name: radpostauth_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.radpostauth_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: radpostauth_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.radpostauth_id_seq OWNED BY public.radpostauth.id;


--
-- Name: radreply; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.radreply (
    id integer NOT NULL,
    username character varying(64),
    attribute character varying(64),
    op character varying(2),
    value character varying(253)
);


--
-- Name: radreply_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.radreply_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: radreply_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.radreply_id_seq OWNED BY public.radreply.id;


--
-- Name: radusergroup; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.radusergroup (
    id integer NOT NULL,
    username text DEFAULT ''::text NOT NULL,
    groupname text DEFAULT ''::text NOT NULL,
    priority integer DEFAULT 0 NOT NULL
);


--
-- Name: radusergroup_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.radusergroup_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: radusergroup_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.radusergroup_id_seq OWNED BY public.radusergroup.id;


--
-- Name: refunds; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: regions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.regions (
    idxno bigint NOT NULL,
    region_code character varying(50) NOT NULL,
    name character varying(150) NOT NULL,
    description character varying(255),
    is_active boolean DEFAULT true,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: regions_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.regions_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: regions_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.regions_idxno_seq OWNED BY public.regions.idxno;


--
-- Name: revenue_share_rules; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.revenue_share_rules (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    agreement_id uuid NOT NULL,
    service_type character varying(20) NOT NULL,
    calculation_basis character varying(40) NOT NULL,
    rate_value numeric(19,4) NOT NULL,
    currency character varying(10) DEFAULT 'KES'::character varying NOT NULL,
    is_active boolean DEFAULT true,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: role_menu_permissions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.role_menu_permissions (
    idxno bigint NOT NULL,
    role_id bigint NOT NULL,
    menu_item_id bigint NOT NULL,
    can_view boolean DEFAULT true,
    can_create boolean DEFAULT false,
    can_edit boolean DEFAULT false,
    can_delete boolean DEFAULT false
);


--
-- Name: role_menu_permissions_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.role_menu_permissions_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: role_menu_permissions_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.role_menu_permissions_idxno_seq OWNED BY public.role_menu_permissions.idxno;


--
-- Name: roles; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.roles (
    idxno bigint NOT NULL,
    name character varying(50) NOT NULL,
    description character varying(255),
    created_at timestamp with time zone DEFAULT now(),
    role_code character varying(10) NOT NULL
);


--
-- Name: roles_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.roles_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: roles_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.roles_idxno_seq OWNED BY public.roles.idxno;


--
-- Name: router_health_snapshots; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.router_health_snapshots (
    idxno bigint NOT NULL,
    router_id bigint NOT NULL,
    cpu_usage integer NOT NULL,
    total_memory bigint NOT NULL,
    free_memory bigint NOT NULL,
    temperature numeric(5,2),
    active_pppoe_sessions integer DEFAULT 0,
    active_hotspot_sessions integer DEFAULT 0,
    uptime character varying(50) NOT NULL,
    latency_ms integer DEFAULT 0,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: router_health_snapshots_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.router_health_snapshots_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: router_health_snapshots_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.router_health_snapshots_idxno_seq OWNED BY public.router_health_snapshots.idxno;


--
-- Name: router_ownership_history; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.router_ownership_history (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    router_id bigint NOT NULL,
    investor_id uuid NOT NULL,
    agreement_id uuid,
    start_date timestamp without time zone NOT NULL,
    end_date timestamp without time zone,
    notes text,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: service_credits; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.service_credits (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    customer_idxno bigint NOT NULL,
    outage_id uuid,
    company_id character varying(50) NOT NULL,
    credit_amount numeric(19,2) DEFAULT 0.00 NOT NULL,
    credit_reason text,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    customer_id uuid,
    station_id character varying(50),
    applied boolean DEFAULT false,
    updated_at timestamp without time zone
);


--
-- Name: service_entitlements; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.service_entitlements (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    entitlement_code character varying(50) NOT NULL,
    customer_id bigint NOT NULL,
    service_order_id uuid NOT NULL,
    package_id bigint,
    pppoe_package_id uuid,
    service_type character varying(20) NOT NULL,
    device_class character varying(20) DEFAULT 'PHONE'::character varying,
    router_id bigint NOT NULL,
    station_id bigint,
    mac_address character varying(30),
    ip_address character varying(50),
    starts_at timestamp without time zone NOT NULL,
    expires_at timestamp without time zone NOT NULL,
    total_quota_bytes bigint DEFAULT 0,
    used_quota_bytes bigint DEFAULT 0,
    status character varying(30) DEFAULT 'AUTHORIZED'::character varying NOT NULL,
    company_id uuid NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone
);


--
-- Name: service_orders; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.service_orders (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    order_number character varying(50) NOT NULL,
    customer_id bigint NOT NULL,
    package_id bigint NOT NULL,
    amount numeric(19,2) NOT NULL,
    currency character varying(10) DEFAULT 'KES'::character varying NOT NULL,
    service_type character varying(20) NOT NULL,
    status character varying(30) DEFAULT 'PAYMENT_PENDING'::character varying NOT NULL,
    company_id uuid NOT NULL,
    station_id bigint,
    router_id bigint,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp without time zone,
    pppoe_package_id uuid,
    provisioning_secret character varying(64),
    CONSTRAINT chk_service_type CHECK (((service_type)::text = ANY (ARRAY[('HOTSPOT'::character varying)::text, ('PPPOE'::character varying)::text, ('TV'::character varying)::text, ('ENTERPRISE'::character varying)::text, ('GENERIC'::character varying)::text])))
);


--
-- Name: session_accounting_policies; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.session_accounting_policies (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    company_id character varying(50) NOT NULL,
    outage_policy character varying(30) DEFAULT 'PAUSE'::character varying NOT NULL,
    is_default boolean DEFAULT true,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    station_id character varying(50),
    credit_percentage integer,
    minimum_outage_minutes integer,
    is_active boolean DEFAULT true,
    updated_at timestamp without time zone
);


--
-- Name: sessions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sessions (
    idxno bigint NOT NULL,
    username character varying(50) NOT NULL,
    acno character varying(100),
    ip_address inet,
    payment_ref character varying(100),
    payment_mode character varying(50),
    mac_address character varying(50),
    router character varying(100),
    mikrotik character varying(100),
    session_start timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    session_timer interval,
    session_status boolean DEFAULT true,
    session_end timestamp without time zone,
    last_online timestamp without time zone,
    package character varying(100),
    subscription_category character varying(50),
    lost_time character varying(100),
    device_type character varying(50)
);


--
-- Name: sessions_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.sessions_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: sessions_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.sessions_idxno_seq OWNED BY public.sessions.idxno;


--
-- Name: sms_messages; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sms_messages (
    id bigint NOT NULL,
    customer_idxno bigint,
    phone_number character varying(20),
    direction character varying(10) DEFAULT 'OUTBOUND'::character varying NOT NULL,
    template_code character varying(60),
    content text,
    status character varying(20) DEFAULT 'SENT'::character varying NOT NULL,
    sent_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
    company_id character varying(50)
);


--
-- Name: sms_messages_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.sms_messages_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: sms_messages_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.sms_messages_id_seq OWNED BY public.sms_messages.id;


--
-- Name: statements; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.statements (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    start_date date NOT NULL,
    end_date date NOT NULL,
    pdf_url text,
    total_charges numeric(19,2) DEFAULT 0 NOT NULL,
    total_payments numeric(19,2) DEFAULT 0 NOT NULL,
    balance_due numeric(19,2) DEFAULT 0 NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    station_id character varying(50),
    company_id character varying(50),
    customer_idxno bigint,
    statement_date date,
    total_amount numeric(19,2),
    generated_at timestamp without time zone
);


--
-- Name: stations; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.stations (
    idxno bigint NOT NULL,
    location_idxno bigint NOT NULL,
    name character varying(150) NOT NULL,
    power_type character varying(50) DEFAULT 'GRID'::character varying,
    backhaul_type character varying(50) DEFAULT 'FIBER'::character varying,
    is_active boolean DEFAULT true,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: stations_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.stations_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: stations_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.stations_idxno_seq OWNED BY public.stations.idxno;


--
-- Name: subscribers; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.subscribers (
    idxno bigint NOT NULL,
    acno character varying(100) NOT NULL,
    accesspoint character varying(50),
    ip text,
    package text NOT NULL,
    custtype character varying(50) NOT NULL,
    issub_active boolean DEFAULT true,
    lastactivedate timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    user_idxno bigint,
    expiry_date timestamp without time zone,
    rate_limit character varying(50),
    station_id character varying(50),
    company_id character varying(50)
);


--
-- Name: subscribers_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

ALTER TABLE public.subscribers ALTER COLUMN idxno ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.subscribers_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: sys_parameters; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_parameters (
    idxno bigint NOT NULL,
    param_code character varying(255) NOT NULL,
    param_name character varying(255) NOT NULL,
    param_cat character varying(255) NOT NULL,
    param_assoc character varying(255),
    item_code character varying(255),
    visible smallint DEFAULT 1,
    sort_order integer DEFAULT 0,
    created_at timestamp with time zone DEFAULT now(),
    updated_at timestamp with time zone DEFAULT now()
);


--
-- Name: sys_parameters_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

ALTER TABLE public.sys_parameters ALTER COLUMN idxno ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.sys_parameters_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: ticket_comments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ticket_comments (
    idxno bigint NOT NULL,
    ticket_id bigint NOT NULL,
    author_user_id bigint,
    author_customer_id bigint,
    comment text NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_active boolean DEFAULT true
);


--
-- Name: ticket_comments_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.ticket_comments_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: ticket_comments_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.ticket_comments_idxno_seq OWNED BY public.ticket_comments.idxno;


--
-- Name: ticket_number_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.ticket_number_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: tickets; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.tickets (
    idxno bigint NOT NULL,
    ticket_number character varying(20) NOT NULL,
    title character varying(255) NOT NULL,
    description text NOT NULL,
    status character varying(20) NOT NULL,
    priority character varying(20) NOT NULL,
    creator_user_id bigint,
    creator_customer_id bigint,
    assigned_agent_id bigint,
    customer_id bigint,
    router_id bigint,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    resolved_at timestamp without time zone,
    closed_at timestamp without time zone,
    sla_deadline timestamp without time zone NOT NULL,
    is_escalated boolean DEFAULT false,
    is_active boolean DEFAULT true,
    version bigint DEFAULT 0,
    station_id character varying(50),
    company_id character varying(50),
    pppoe_username character varying(100),
    pppoe_router_ip character varying(100),
    pppoe_account_status character varying(50),
    pppoe_account_id uuid
);


--
-- Name: tickets_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.tickets_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: tickets_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.tickets_idxno_seq OWNED BY public.tickets.idxno;


--
-- Name: trigger_payments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.trigger_payments (
    package_id integer,
    datecreated timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    paymentmode character varying(50),
    customer_number character varying(100),
    issuccessfull boolean,
    package_uuid uuid,
    voucher_code character varying(20),
    checkout_request_id character varying(100),
    mpesa_receipt character varying(100),
    status character varying(50) DEFAULT 'PENDING'::character varying,
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    amount numeric(19,2),
    merchant_request_id character varying(100),
    updated_at timestamp without time zone,
    customer_id uuid,
    company_id character varying(50),
    station_id bigint,
    router_id bigint,
    transaction_reference character varying(100),
    mac_address character varying(30),
    idempotency_key character varying(120),
    session_id bigint,
    station_code character varying(50),
    settled_at timestamp without time zone,
    provisioned_at timestamp without time zone,
    provisioning_attempts integer DEFAULT 0,
    provisioning_last_attempt_at timestamp without time zone,
    provisioning_last_error character varying(500),
    customer_idxno bigint,
    verify_phone character varying(20),
    tv_entitlement_id uuid,
    idempotency_body_hash character varying(64)
);


--
-- Name: tunnel_ip_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.tunnel_ip_seq
    START WITH 4
    INCREMENT BY 1
    MINVALUE 4
    MAXVALUE 65534
    CACHE 1;


--
-- Name: user_notifications; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.user_notifications (
    idxno bigint NOT NULL,
    user_id bigint NOT NULL,
    title character varying(150) NOT NULL,
    message text NOT NULL,
    notification_type character varying(50),
    is_read boolean DEFAULT false,
    reference_id bigint,
    reference_table character varying(50),
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: user_notifications_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.user_notifications_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: user_notifications_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.user_notifications_idxno_seq OWNED BY public.user_notifications.idxno;


--
-- Name: users; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.users (
    idxno bigint NOT NULL,
    username character varying(50) NOT NULL,
    userid character varying(20) NOT NULL,
    password text NOT NULL,
    role character varying(20) NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    isactive boolean DEFAULT true,
    fname character varying(50) NOT NULL,
    middle_name character varying(50),
    other_name character varying(50),
    full_name character varying(255) GENERATED ALWAYS AS (TRIM(BOTH FROM ((((fname)::text || ' '::text) || COALESCE(((middle_name)::text || ' '::text), ''::text)) || (COALESCE(other_name, ''::character varying))::text))) STORED,
    email character varying(100),
    phone_number character varying(20),
    can_login boolean DEFAULT true,
    station_id character varying(50),
    company_id character varying(50),
    failed_login_attempts integer DEFAULT 0 NOT NULL,
    account_locked boolean DEFAULT false NOT NULL,
    last_login_at timestamp without time zone,
    investor_id uuid,
    region_id bigint
);


--
-- Name: users_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.users_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: users_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.users_idxno_seq OWNED BY public.users.idxno;


--
-- Name: v_account_balance; Type: VIEW; Schema: public; Owner: -
--

CREATE VIEW public.v_account_balance AS
 SELECT company_id,
    account_code,
    sum(amount) AS balance,
    count(*) AS posting_count
   FROM public.account_postings
  GROUP BY company_id, account_code;


--
-- Name: voucher_batches; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.voucher_batches (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    batch_number character varying(50) NOT NULL,
    company_id character varying(50) NOT NULL,
    package_id bigint NOT NULL,
    package_name character varying(100) NOT NULL,
    quantity integer NOT NULL,
    unit_price numeric(19,2) NOT NULL,
    total_value numeric(19,2) NOT NULL,
    code_prefix character varying(10),
    code_length integer DEFAULT 8,
    channel character varying(20) DEFAULT 'CASH'::character varying NOT NULL,
    status character varying(30) DEFAULT 'ACTIVE'::character varying,
    created_by_username character varying(100) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
    session_batch_id character varying(50),
    station_id character varying(50)
);


--
-- Name: voucher_idempotency_keys; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: voucher_idempotency_keys_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.voucher_idempotency_keys_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: voucher_idempotency_keys_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.voucher_idempotency_keys_id_seq OWNED BY public.voucher_idempotency_keys.id;


--
-- Name: vouchers; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.vouchers (
    idxno bigint NOT NULL,
    voucher_code character varying(50) NOT NULL,
    package_id bigint NOT NULL,
    amount numeric(12,2),
    validity_days integer,
    number_of_voucher integer,
    is_used boolean DEFAULT false,
    send_sms boolean DEFAULT false,
    used_by_user_id bigint,
    used_by_username character varying(100),
    used_at timestamp without time zone,
    expires_at timestamp without time zone,
    status character varying(30) DEFAULT 'ACTIVE'::character varying,
    generated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    generated_by character varying(50),
    batch_no character varying(50),
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: vouchers_idxno_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.vouchers_idxno_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: vouchers_idxno_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.vouchers_idxno_seq OWNED BY public.vouchers.idxno;


--
-- Name: write_offs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.write_offs (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    amount numeric(19,2) NOT NULL,
    reason character varying(255) NOT NULL,
    account_code character varying(50) NOT NULL,
    status character varying(20) DEFAULT 'PENDING'::character varying NOT NULL,
    station_id character varying(50),
    company_id character varying(50),
    created_at timestamp without time zone NOT NULL,
    processed_at timestamp without time zone
);


--
-- Name: access_services idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.access_services ALTER COLUMN idxno SET DEFAULT nextval('public.access_services_idxno_seq'::regclass);


--
-- Name: accounts idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.accounts ALTER COLUMN idxno SET DEFAULT nextval('public.accounts_idxno_seq'::regclass);


--
-- Name: api_idempotency_cache cache_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.api_idempotency_cache ALTER COLUMN cache_id SET DEFAULT nextval('public.api_idempotency_cache_cache_id_seq'::regclass);


--
-- Name: apiuser idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.apiuser ALTER COLUMN idxno SET DEFAULT nextval('public.apiuser_idxno_seq'::regclass);


--
-- Name: asset_item asset_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item ALTER COLUMN asset_id SET DEFAULT nextval('public.asset_item_asset_id_seq'::regclass);


--
-- Name: asset_item_history history_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item_history ALTER COLUMN history_id SET DEFAULT nextval('public.asset_item_history_history_id_seq'::regclass);


--
-- Name: audit_log idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.audit_log ALTER COLUMN idxno SET DEFAULT nextval('public.audit_log_idxno_seq'::regclass);


--
-- Name: customer_devices idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_devices ALTER COLUMN idxno SET DEFAULT nextval('public.customer_devices_idxno_seq'::regclass);


--
-- Name: customer_notes id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_notes ALTER COLUMN id SET DEFAULT nextval('public.customer_notes_id_seq'::regclass);


--
-- Name: customer_subscriptions idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_subscriptions ALTER COLUMN idxno SET DEFAULT nextval('public.customer_subscriptions_idxno_seq'::regclass);


--
-- Name: customers idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customers ALTER COLUMN idxno SET DEFAULT nextval('public.customers_idxno_seq'::regclass);


--
-- Name: device_mac_history id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_mac_history ALTER COLUMN id SET DEFAULT nextval('public.device_mac_history_id_seq'::regclass);


--
-- Name: device_ports idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_ports ALTER COLUMN idxno SET DEFAULT nextval('public.device_ports_idxno_seq'::regclass);


--
-- Name: expenses idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.expenses ALTER COLUMN idxno SET DEFAULT nextval('public.expenses_idxno_seq'::regclass);


--
-- Name: hotspot_session id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.hotspot_session ALTER COLUMN id SET DEFAULT nextval('public.hotspot_session_id_seq'::regclass);


--
-- Name: internet_package id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.internet_package ALTER COLUMN id SET DEFAULT nextval('public.internet_package_id_seq'::regclass);


--
-- Name: internet_packages idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.internet_packages ALTER COLUMN idxno SET DEFAULT nextval('public.internet_packages_idxno_seq'::regclass);


--
-- Name: invoices id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.invoices ALTER COLUMN id SET DEFAULT nextval('public.invoices_id_seq'::regclass);


--
-- Name: ledger_entries idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ledger_entries ALTER COLUMN idxno SET DEFAULT nextval('public.ledger_entries_idxno_seq'::regclass);


--
-- Name: locations idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.locations ALTER COLUMN idxno SET DEFAULT nextval('public.locations_idxno_seq'::regclass);


--
-- Name: menu_items idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.menu_items ALTER COLUMN idxno SET DEFAULT nextval('public.menu_items_idxno_seq'::regclass);


--
-- Name: mikrotik_command_templates idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.mikrotik_command_templates ALTER COLUMN idxno SET DEFAULT nextval('public.mikrotik_command_templates_idxno_seq'::regclass);


--
-- Name: mikrotik_routers idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.mikrotik_routers ALTER COLUMN idxno SET DEFAULT nextval('public.mikrotik_routers_idxno_seq'::regclass);


--
-- Name: nas id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.nas ALTER COLUMN id SET DEFAULT nextval('public.nas_id_seq'::regclass);


--
-- Name: network_credentials id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_credentials ALTER COLUMN id SET DEFAULT nextval('public.network_credentials_id_seq'::regclass);


--
-- Name: network_device id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_device ALTER COLUMN id SET DEFAULT nextval('public.network_device_id_seq'::regclass);


--
-- Name: network_devices idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_devices ALTER COLUMN idxno SET DEFAULT nextval('public.network_devices_idxno_seq'::regclass);


--
-- Name: network_ip_pool pool_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_ip_pool ALTER COLUMN pool_id SET DEFAULT nextval('public.network_ip_pool_pool_id_seq'::regclass);


--
-- Name: network_routers idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_routers ALTER COLUMN idxno SET DEFAULT nextval('public.network_routers_idxno_seq'::regclass);


--
-- Name: notification_campaigns idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notification_campaigns ALTER COLUMN idxno SET DEFAULT nextval('public.notification_campaigns_idxno_seq'::regclass);


--
-- Name: notification_logs idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notification_logs ALTER COLUMN idxno SET DEFAULT nextval('public.notification_logs_idxno_seq'::regclass);


--
-- Name: notification_providers idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notification_providers ALTER COLUMN idxno SET DEFAULT nextval('public.notification_providers_idxno_seq'::regclass);


--
-- Name: notification_templates idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notification_templates ALTER COLUMN idxno SET DEFAULT nextval('public.notification_templates_idxno_seq'::regclass);


--
-- Name: orphaned_mpesa_callbacks id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orphaned_mpesa_callbacks ALTER COLUMN id SET DEFAULT nextval('public.orphaned_mpesa_callbacks_id_seq'::regclass);


--
-- Name: otp_tokens id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.otp_tokens ALTER COLUMN id SET DEFAULT nextval('public.otp_tokens_id_seq'::regclass);


--
-- Name: payments idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.payments ALTER COLUMN idxno SET DEFAULT nextval('public.payments_idxno_seq'::regclass);


--
-- Name: radacct radacctid; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radacct ALTER COLUMN radacctid SET DEFAULT nextval('public.radacct_radacctid_seq'::regclass);


--
-- Name: radcheck id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radcheck ALTER COLUMN id SET DEFAULT nextval('public.radcheck_id_seq'::regclass);


--
-- Name: radgroupcheck id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radgroupcheck ALTER COLUMN id SET DEFAULT nextval('public.radgroupcheck_id_seq'::regclass);


--
-- Name: radgroupreply id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radgroupreply ALTER COLUMN id SET DEFAULT nextval('public.radgroupreply_id_seq'::regclass);


--
-- Name: radpostauth id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radpostauth ALTER COLUMN id SET DEFAULT nextval('public.radpostauth_id_seq'::regclass);


--
-- Name: radreply id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radreply ALTER COLUMN id SET DEFAULT nextval('public.radreply_id_seq'::regclass);


--
-- Name: radusergroup id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radusergroup ALTER COLUMN id SET DEFAULT nextval('public.radusergroup_id_seq'::regclass);


--
-- Name: regions idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.regions ALTER COLUMN idxno SET DEFAULT nextval('public.regions_idxno_seq'::regclass);


--
-- Name: role_menu_permissions idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.role_menu_permissions ALTER COLUMN idxno SET DEFAULT nextval('public.role_menu_permissions_idxno_seq'::regclass);


--
-- Name: roles idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.roles ALTER COLUMN idxno SET DEFAULT nextval('public.roles_idxno_seq'::regclass);


--
-- Name: router_health_snapshots idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.router_health_snapshots ALTER COLUMN idxno SET DEFAULT nextval('public.router_health_snapshots_idxno_seq'::regclass);


--
-- Name: sessions idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sessions ALTER COLUMN idxno SET DEFAULT nextval('public.sessions_idxno_seq'::regclass);


--
-- Name: sms_messages id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sms_messages ALTER COLUMN id SET DEFAULT nextval('public.sms_messages_id_seq'::regclass);


--
-- Name: stations idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.stations ALTER COLUMN idxno SET DEFAULT nextval('public.stations_idxno_seq'::regclass);


--
-- Name: ticket_comments idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ticket_comments ALTER COLUMN idxno SET DEFAULT nextval('public.ticket_comments_idxno_seq'::regclass);


--
-- Name: tickets idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tickets ALTER COLUMN idxno SET DEFAULT nextval('public.tickets_idxno_seq'::regclass);


--
-- Name: user_notifications idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_notifications ALTER COLUMN idxno SET DEFAULT nextval('public.user_notifications_idxno_seq'::regclass);


--
-- Name: users idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users ALTER COLUMN idxno SET DEFAULT nextval('public.users_idxno_seq'::regclass);


--
-- Name: voucher_idempotency_keys id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.voucher_idempotency_keys ALTER COLUMN id SET DEFAULT nextval('public.voucher_idempotency_keys_id_seq'::regclass);


--
-- Name: vouchers idxno; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.vouchers ALTER COLUMN idxno SET DEFAULT nextval('public.vouchers_idxno_seq'::regclass);


--
-- Name: access_services access_services_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.access_services
    ADD CONSTRAINT access_services_pkey PRIMARY KEY (idxno);


--
-- Name: account_postings account_postings_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_postings
    ADD CONSTRAINT account_postings_pkey PRIMARY KEY (id);


--
-- Name: accounts accounts_account_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.accounts
    ADD CONSTRAINT accounts_account_code_key UNIQUE (account_code);


--
-- Name: accounts accounts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.accounts
    ADD CONSTRAINT accounts_pkey PRIMARY KEY (idxno);


--
-- Name: api_idempotency_cache api_idempotency_cache_idempotency_key_principal_name_endpoi_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.api_idempotency_cache
    ADD CONSTRAINT api_idempotency_cache_idempotency_key_principal_name_endpoi_key UNIQUE (idempotency_key, principal_name, endpoint);


--
-- Name: api_idempotency_cache api_idempotency_cache_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.api_idempotency_cache
    ADD CONSTRAINT api_idempotency_cache_pkey PRIMARY KEY (cache_id);


--
-- Name: apiuser apiuser_email_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.apiuser
    ADD CONSTRAINT apiuser_email_key UNIQUE (email);


--
-- Name: apiuser apiuser_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.apiuser
    ADD CONSTRAINT apiuser_pkey PRIMARY KEY (idxno);


--
-- Name: apiuser apiuser_username_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.apiuser
    ADD CONSTRAINT apiuser_username_key UNIQUE (username);


--
-- Name: app_settings app_settings_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.app_settings
    ADD CONSTRAINT app_settings_pkey PRIMARY KEY (key);


--
-- Name: asset_item asset_item_asset_tag_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item
    ADD CONSTRAINT asset_item_asset_tag_key UNIQUE (asset_tag);


--
-- Name: asset_item_history asset_item_history_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item_history
    ADD CONSTRAINT asset_item_history_pkey PRIMARY KEY (history_id);


--
-- Name: asset_item asset_item_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item
    ADD CONSTRAINT asset_item_pkey PRIMARY KEY (asset_id);


--
-- Name: asset_item asset_item_serial_number_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item
    ADD CONSTRAINT asset_item_serial_number_key UNIQUE (serial_number);


--
-- Name: audit_log audit_log_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.audit_log
    ADD CONSTRAINT audit_log_pkey PRIMARY KEY (idxno);


--
-- Name: chart_of_accounts chart_of_accounts_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.chart_of_accounts
    ADD CONSTRAINT chart_of_accounts_code_key UNIQUE (code);


--
-- Name: chart_of_accounts chart_of_accounts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.chart_of_accounts
    ADD CONSTRAINT chart_of_accounts_pkey PRIMARY KEY (id);


--
-- Name: companies companies_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.companies
    ADD CONSTRAINT companies_code_key UNIQUE (code);


--
-- Name: companies companies_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.companies
    ADD CONSTRAINT companies_pkey PRIMARY KEY (id);


--
-- Name: customer_notes customer_notes_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_notes
    ADD CONSTRAINT customer_notes_pkey PRIMARY KEY (id);


--
-- Name: customer_subscriptions customer_subscriptions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_subscriptions
    ADD CONSTRAINT customer_subscriptions_pkey PRIMARY KEY (idxno);


--
-- Name: customers customers_email_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customers
    ADD CONSTRAINT customers_email_key UNIQUE (email);


--
-- Name: customers customers_phone_number_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customers
    ADD CONSTRAINT customers_phone_number_key UNIQUE (phone_number);


--
-- Name: customers customers_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customers
    ADD CONSTRAINT customers_pkey PRIMARY KEY (idxno);


--
-- Name: customers customers_username_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customers
    ADD CONSTRAINT customers_username_key UNIQUE (username);


--
-- Name: device_mac_history device_mac_history_phone_number_mac_address_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_mac_history
    ADD CONSTRAINT device_mac_history_phone_number_mac_address_key UNIQUE (phone_number, mac_address);


--
-- Name: device_mac_history device_mac_history_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_mac_history
    ADD CONSTRAINT device_mac_history_pkey PRIMARY KEY (id);


--
-- Name: device_ports device_ports_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_ports
    ADD CONSTRAINT device_ports_pkey PRIMARY KEY (idxno);


--
-- Name: expenses expenses_expense_number_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.expenses
    ADD CONSTRAINT expenses_expense_number_key UNIQUE (expense_number);


--
-- Name: expenses expenses_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.expenses
    ADD CONSTRAINT expenses_pkey PRIMARY KEY (idxno);


--
-- Name: hotspot_billing_events hotspot_billing_events_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.hotspot_billing_events
    ADD CONSTRAINT hotspot_billing_events_pkey PRIMARY KEY (id);


--
-- Name: hotspot_new_sessions hotspot_new_sessions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.hotspot_new_sessions
    ADD CONSTRAINT hotspot_new_sessions_pkey PRIMARY KEY (id);


--
-- Name: hotspot_packages hotspot_packages_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.hotspot_packages
    ADD CONSTRAINT hotspot_packages_pkey PRIMARY KEY (id);


--
-- Name: hotspot_session hotspot_session_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.hotspot_session
    ADD CONSTRAINT hotspot_session_pkey PRIMARY KEY (id);


--
-- Name: hotspot_vouchers hotspot_vouchers_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.hotspot_vouchers
    ADD CONSTRAINT hotspot_vouchers_code_key UNIQUE (code);


--
-- Name: hotspot_vouchers hotspot_vouchers_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.hotspot_vouchers
    ADD CONSTRAINT hotspot_vouchers_pkey PRIMARY KEY (id);


--
-- Name: internet_package internet_package_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.internet_package
    ADD CONSTRAINT internet_package_pkey PRIMARY KEY (id);


--
-- Name: internet_packages internet_packages_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.internet_packages
    ADD CONSTRAINT internet_packages_pkey PRIMARY KEY (idxno);


--
-- Name: investor_agreements investor_agreements_agreement_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.investor_agreements
    ADD CONSTRAINT investor_agreements_agreement_code_key UNIQUE (agreement_code);


--
-- Name: investor_agreements investor_agreements_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.investor_agreements
    ADD CONSTRAINT investor_agreements_pkey PRIMARY KEY (id);


--
-- Name: investor_billing_snapshots investor_billing_snapshots_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.investor_billing_snapshots
    ADD CONSTRAINT investor_billing_snapshots_pkey PRIMARY KEY (id);


--
-- Name: investor_billing_snapshots investor_billing_snapshots_snapshot_number_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.investor_billing_snapshots
    ADD CONSTRAINT investor_billing_snapshots_snapshot_number_key UNIQUE (snapshot_number);


--
-- Name: investor_portal_sessions investor_portal_sessions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.investor_portal_sessions
    ADD CONSTRAINT investor_portal_sessions_pkey PRIMARY KEY (id);


--
-- Name: invoices invoices_invoice_number_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.invoices
    ADD CONSTRAINT invoices_invoice_number_key UNIQUE (invoice_number);


--
-- Name: invoices invoices_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.invoices
    ADD CONSTRAINT invoices_pkey PRIMARY KEY (id);


--
-- Name: jwt_blacklist jwt_blacklist_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.jwt_blacklist
    ADD CONSTRAINT jwt_blacklist_pkey PRIMARY KEY (id);


--
-- Name: jwt_blacklist jwt_blacklist_token_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.jwt_blacklist
    ADD CONSTRAINT jwt_blacklist_token_key UNIQUE (token);


--
-- Name: ledger_entries ledger_entries_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ledger_entries
    ADD CONSTRAINT ledger_entries_pkey PRIMARY KEY (idxno);


--
-- Name: locations locations_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.locations
    ADD CONSTRAINT locations_pkey PRIMARY KEY (idxno);


--
-- Name: menu_items menu_items_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.menu_items
    ADD CONSTRAINT menu_items_pkey PRIMARY KEY (idxno);


--
-- Name: mikrotik_command_templates mikrotik_command_templates_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.mikrotik_command_templates
    ADD CONSTRAINT mikrotik_command_templates_pkey PRIMARY KEY (idxno);


--
-- Name: mikrotik_routers mikrotik_routers_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.mikrotik_routers
    ADD CONSTRAINT mikrotik_routers_pkey PRIMARY KEY (idxno);


--
-- Name: mpesa_reconciliation_entry mpesa_reconciliation_entry_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.mpesa_reconciliation_entry
    ADD CONSTRAINT mpesa_reconciliation_entry_pkey PRIMARY KEY (id);


--
-- Name: mpesa_transaction_status_audit mpesa_transaction_status_audit_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.mpesa_transaction_status_audit
    ADD CONSTRAINT mpesa_transaction_status_audit_pkey PRIMARY KEY (id);


--
-- Name: nas nas_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.nas
    ADD CONSTRAINT nas_pkey PRIMARY KEY (id);


--
-- Name: nasreload nasreload_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.nasreload
    ADD CONSTRAINT nasreload_pkey PRIMARY KEY (nasipaddress);


--
-- Name: net_packages net_packages_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.net_packages
    ADD CONSTRAINT net_packages_pkey PRIMARY KEY (idxno);


--
-- Name: network_credentials network_credentials_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_credentials
    ADD CONSTRAINT network_credentials_pkey PRIMARY KEY (id);


--
-- Name: network_device network_device_ip_address_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_device
    ADD CONSTRAINT network_device_ip_address_key UNIQUE (ip_address);


--
-- Name: network_device network_device_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_device
    ADD CONSTRAINT network_device_pkey PRIMARY KEY (id);


--
-- Name: network_device network_device_winbox_tunnel_port_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_device
    ADD CONSTRAINT network_device_winbox_tunnel_port_key UNIQUE (winbox_tunnel_port);


--
-- Name: network_device network_device_wireguard_public_key_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_device
    ADD CONSTRAINT network_device_wireguard_public_key_key UNIQUE (wireguard_public_key);


--
-- Name: network_devices network_devices_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_devices
    ADD CONSTRAINT network_devices_pkey PRIMARY KEY (idxno);


--
-- Name: network_ip_pool network_ip_pool_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_ip_pool
    ADD CONSTRAINT network_ip_pool_pkey PRIMARY KEY (pool_id);


--
-- Name: network_outages network_outages_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_outages
    ADD CONSTRAINT network_outages_pkey PRIMARY KEY (id);


--
-- Name: network_routers network_routers_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_routers
    ADD CONSTRAINT network_routers_pkey PRIMARY KEY (idxno);


--
-- Name: notification_campaigns notification_campaigns_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notification_campaigns
    ADD CONSTRAINT notification_campaigns_pkey PRIMARY KEY (idxno);


--
-- Name: notification_logs notification_logs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notification_logs
    ADD CONSTRAINT notification_logs_pkey PRIMARY KEY (idxno);


--
-- Name: notification_providers notification_providers_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notification_providers
    ADD CONSTRAINT notification_providers_pkey PRIMARY KEY (idxno);


--
-- Name: notification_templates notification_templates_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notification_templates
    ADD CONSTRAINT notification_templates_pkey PRIMARY KEY (idxno);


--
-- Name: notification_templates notification_templates_template_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notification_templates
    ADD CONSTRAINT notification_templates_template_code_key UNIQUE (template_code);


--
-- Name: orphaned_mpesa_callbacks orphaned_mpesa_callbacks_checkout_request_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orphaned_mpesa_callbacks
    ADD CONSTRAINT orphaned_mpesa_callbacks_checkout_request_id_key UNIQUE (checkout_request_id);


--
-- Name: orphaned_mpesa_callbacks orphaned_mpesa_callbacks_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orphaned_mpesa_callbacks
    ADD CONSTRAINT orphaned_mpesa_callbacks_pkey PRIMARY KEY (id);


--
-- Name: otp_tokens otp_tokens_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.otp_tokens
    ADD CONSTRAINT otp_tokens_pkey PRIMARY KEY (id);


--
-- Name: payment_accounts payment_accounts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.payment_accounts
    ADD CONSTRAINT payment_accounts_pkey PRIMARY KEY (id);


--
-- Name: payment_gateway_events payment_gateway_events_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.payment_gateway_events
    ADD CONSTRAINT payment_gateway_events_pkey PRIMARY KEY (id);


--
-- Name: payment_intents payment_intents_checkout_request_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.payment_intents
    ADD CONSTRAINT payment_intents_checkout_request_id_key UNIQUE (checkout_request_id);


--
-- Name: payment_intents payment_intents_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.payment_intents
    ADD CONSTRAINT payment_intents_pkey PRIMARY KEY (id);


--
-- Name: payments payments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.payments
    ADD CONSTRAINT payments_pkey PRIMARY KEY (idxno);


--
-- Name: payments payments_receipt_number_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.payments
    ADD CONSTRAINT payments_receipt_number_key UNIQUE (receipt_number);


--
-- Name: customer_devices pk_customer_devices; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_devices
    ADD CONSTRAINT pk_customer_devices PRIMARY KEY (idxno);


--
-- Name: pppoe_accounts pppoe_accounts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_accounts
    ADD CONSTRAINT pppoe_accounts_pkey PRIMARY KEY (id);


--
-- Name: pppoe_accounts pppoe_accounts_username_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_accounts
    ADD CONSTRAINT pppoe_accounts_username_key UNIQUE (username);


--
-- Name: pppoe_alert_configs pppoe_alert_configs_customer_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_alert_configs
    ADD CONSTRAINT pppoe_alert_configs_customer_id_key UNIQUE (customer_id);


--
-- Name: pppoe_alert_configs pppoe_alert_configs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_alert_configs
    ADD CONSTRAINT pppoe_alert_configs_pkey PRIMARY KEY (id);


--
-- Name: pppoe_packages pppoe_packages_name_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_packages
    ADD CONSTRAINT pppoe_packages_name_key UNIQUE (name);


--
-- Name: pppoe_packages pppoe_packages_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_packages
    ADD CONSTRAINT pppoe_packages_pkey PRIMARY KEY (id);


--
-- Name: pppoe_payments pppoe_payments_mpesa_receipt_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_payments
    ADD CONSTRAINT pppoe_payments_mpesa_receipt_key UNIQUE (mpesa_receipt);


--
-- Name: pppoe_payments pppoe_payments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_payments
    ADD CONSTRAINT pppoe_payments_pkey PRIMARY KEY (id);


--
-- Name: pppoe_radius_logs pppoe_radius_logs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_radius_logs
    ADD CONSTRAINT pppoe_radius_logs_pkey PRIMARY KEY (id);


--
-- Name: pppoe_subscriptions pppoe_subscriptions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_subscriptions
    ADD CONSTRAINT pppoe_subscriptions_pkey PRIMARY KEY (id);


--
-- Name: provisioning_sessions provisioning_sessions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.provisioning_sessions
    ADD CONSTRAINT provisioning_sessions_pkey PRIMARY KEY (id);


--
-- Name: provisioning_sessions provisioning_sessions_session_token_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.provisioning_sessions
    ADD CONSTRAINT provisioning_sessions_session_token_id_key UNIQUE (session_token_id);


--
-- Name: radacct radacct_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radacct
    ADD CONSTRAINT radacct_pkey PRIMARY KEY (radacctid);


--
-- Name: radcheck radcheck_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radcheck
    ADD CONSTRAINT radcheck_pkey PRIMARY KEY (id);


--
-- Name: radgroupcheck radgroupcheck_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radgroupcheck
    ADD CONSTRAINT radgroupcheck_pkey PRIMARY KEY (id);


--
-- Name: radgroupreply radgroupreply_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radgroupreply
    ADD CONSTRAINT radgroupreply_pkey PRIMARY KEY (id);


--
-- Name: radpostauth radpostauth_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radpostauth
    ADD CONSTRAINT radpostauth_pkey PRIMARY KEY (id);


--
-- Name: radreply radreply_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radreply
    ADD CONSTRAINT radreply_pkey PRIMARY KEY (id);


--
-- Name: radusergroup radusergroup_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radusergroup
    ADD CONSTRAINT radusergroup_pkey PRIMARY KEY (id);


--
-- Name: refunds refunds_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.refunds
    ADD CONSTRAINT refunds_pkey PRIMARY KEY (id);


--
-- Name: regions regions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.regions
    ADD CONSTRAINT regions_pkey PRIMARY KEY (idxno);


--
-- Name: regions regions_region_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.regions
    ADD CONSTRAINT regions_region_code_key UNIQUE (region_code);


--
-- Name: revenue_share_rules revenue_share_rules_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.revenue_share_rules
    ADD CONSTRAINT revenue_share_rules_pkey PRIMARY KEY (id);


--
-- Name: role_menu_permissions role_menu_permissions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.role_menu_permissions
    ADD CONSTRAINT role_menu_permissions_pkey PRIMARY KEY (role_id, menu_item_id);


--
-- Name: roles roles_name_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.roles
    ADD CONSTRAINT roles_name_key UNIQUE (name);


--
-- Name: roles roles_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.roles
    ADD CONSTRAINT roles_pkey PRIMARY KEY (idxno);


--
-- Name: roles roles_role_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.roles
    ADD CONSTRAINT roles_role_code_key UNIQUE (role_code);


--
-- Name: router_health_snapshots router_health_snapshots_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.router_health_snapshots
    ADD CONSTRAINT router_health_snapshots_pkey PRIMARY KEY (idxno);


--
-- Name: router_ownership_history router_ownership_history_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.router_ownership_history
    ADD CONSTRAINT router_ownership_history_pkey PRIMARY KEY (id);


--
-- Name: service_credits service_credits_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.service_credits
    ADD CONSTRAINT service_credits_pkey PRIMARY KEY (id);


--
-- Name: service_entitlements service_entitlements_entitlement_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.service_entitlements
    ADD CONSTRAINT service_entitlements_entitlement_code_key UNIQUE (entitlement_code);


--
-- Name: service_entitlements service_entitlements_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.service_entitlements
    ADD CONSTRAINT service_entitlements_pkey PRIMARY KEY (id);


--
-- Name: service_orders service_orders_order_number_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.service_orders
    ADD CONSTRAINT service_orders_order_number_key UNIQUE (order_number);


--
-- Name: service_orders service_orders_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.service_orders
    ADD CONSTRAINT service_orders_pkey PRIMARY KEY (id);


--
-- Name: session_accounting_policies session_accounting_policies_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.session_accounting_policies
    ADD CONSTRAINT session_accounting_policies_pkey PRIMARY KEY (id);


--
-- Name: sessions sessions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sessions
    ADD CONSTRAINT sessions_pkey PRIMARY KEY (idxno);


--
-- Name: sms_messages sms_messages_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sms_messages
    ADD CONSTRAINT sms_messages_pkey PRIMARY KEY (id);


--
-- Name: statements statements_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.statements
    ADD CONSTRAINT statements_pkey PRIMARY KEY (id);


--
-- Name: stations stations_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.stations
    ADD CONSTRAINT stations_pkey PRIMARY KEY (idxno);


--
-- Name: subscribers subscribers_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.subscribers
    ADD CONSTRAINT subscribers_pkey PRIMARY KEY (idxno);


--
-- Name: sys_parameters sys_parameters_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_parameters
    ADD CONSTRAINT sys_parameters_pkey PRIMARY KEY (idxno);


--
-- Name: ticket_comments ticket_comments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ticket_comments
    ADD CONSTRAINT ticket_comments_pkey PRIMARY KEY (idxno);


--
-- Name: tickets tickets_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tickets
    ADD CONSTRAINT tickets_pkey PRIMARY KEY (idxno);


--
-- Name: tickets tickets_ticket_number_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tickets
    ADD CONSTRAINT tickets_ticket_number_key UNIQUE (ticket_number);


--
-- Name: trigger_payments trigger_payments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.trigger_payments
    ADD CONSTRAINT trigger_payments_pkey PRIMARY KEY (id);


--
-- Name: device_mac_history uk61ea4lmclako3r4mgmqxyxwpe; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_mac_history
    ADD CONSTRAINT uk61ea4lmclako3r4mgmqxyxwpe UNIQUE (phone_number, mac_address);


--
-- Name: roles uk949pwsnk7kxk0px0tbj3r3web; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.roles
    ADD CONSTRAINT uk949pwsnk7kxk0px0tbj3r3web UNIQUE (role_code);


--
-- Name: roles ukofx66keruapi6vyqpv6f2or37; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.roles
    ADD CONSTRAINT ukofx66keruapi6vyqpv6f2or37 UNIQUE (name);


--
-- Name: account_postings uq_account_postings_source; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_postings
    ADD CONSTRAINT uq_account_postings_source UNIQUE (source_type, source_id, account_code);


--
-- Name: customer_devices uq_customer_devices_mac_address; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_devices
    ADD CONSTRAINT uq_customer_devices_mac_address UNIQUE (mac_address);


--
-- Name: mpesa_reconciliation_entry uq_mpesa_reconciliation_date_receipt; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.mpesa_reconciliation_entry
    ADD CONSTRAINT uq_mpesa_reconciliation_date_receipt UNIQUE (reconciliation_date, receipt_no);


--
-- Name: network_ip_pool uq_network_ip_pool_name_device; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_ip_pool
    ADD CONSTRAINT uq_network_ip_pool_name_device UNIQUE (pool_name, network_device_id);


--
-- Name: notification_providers uq_notification_providers_from_email; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notification_providers
    ADD CONSTRAINT uq_notification_providers_from_email UNIQUE (from_email);


--
-- Name: radacct uq_radacct_acctuniqueid; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.radacct
    ADD CONSTRAINT uq_radacct_acctuniqueid UNIQUE (acctuniqueid);


--
-- Name: voucher_idempotency_keys uq_voucher_idempotency_keys; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.voucher_idempotency_keys
    ADD CONSTRAINT uq_voucher_idempotency_keys UNIQUE (company_id, endpoint, idempotency_key);


--
-- Name: user_notifications user_notifications_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_notifications
    ADD CONSTRAINT user_notifications_pkey PRIMARY KEY (idxno);


--
-- Name: users users_email_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_email_key UNIQUE (email);


--
-- Name: users users_phone_number_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_phone_number_key UNIQUE (phone_number);


--
-- Name: users users_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (idxno);


--
-- Name: users users_username_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_username_key UNIQUE (username);


--
-- Name: voucher_batches voucher_batches_batch_number_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.voucher_batches
    ADD CONSTRAINT voucher_batches_batch_number_key UNIQUE (batch_number);


--
-- Name: voucher_batches voucher_batches_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.voucher_batches
    ADD CONSTRAINT voucher_batches_pkey PRIMARY KEY (id);


--
-- Name: voucher_idempotency_keys voucher_idempotency_keys_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.voucher_idempotency_keys
    ADD CONSTRAINT voucher_idempotency_keys_pkey PRIMARY KEY (id);


--
-- Name: vouchers vouchers_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.vouchers
    ADD CONSTRAINT vouchers_pkey PRIMARY KEY (idxno);


--
-- Name: vouchers vouchers_voucher_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.vouchers
    ADD CONSTRAINT vouchers_voucher_code_key UNIQUE (voucher_code);


--
-- Name: write_offs write_offs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.write_offs
    ADD CONSTRAINT write_offs_pkey PRIMARY KEY (id);


--
-- Name: idx_account_postings_account_occurred; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_account_postings_account_occurred ON public.account_postings USING btree (account_code, occurred_at);


--
-- Name: idx_account_postings_company_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_account_postings_company_id ON public.account_postings USING btree (company_id);


--
-- Name: idx_account_postings_customer_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_account_postings_customer_id ON public.account_postings USING btree (customer_id);


--
-- Name: idx_account_postings_router_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_account_postings_router_id ON public.account_postings USING btree (router_id);


--
-- Name: idx_account_postings_service_type; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_account_postings_service_type ON public.account_postings USING btree (service_type);


--
-- Name: idx_account_postings_source; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_account_postings_source ON public.account_postings USING btree (source_type, source_id);


--
-- Name: idx_account_postings_station_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_account_postings_station_id ON public.account_postings USING btree (station_id);


--
-- Name: idx_api_idempotency_cache_created_at; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_api_idempotency_cache_created_at ON public.api_idempotency_cache USING btree (created_at);


--
-- Name: idx_apiuser_email; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_apiuser_email ON public.apiuser USING btree (email);


--
-- Name: idx_apiuser_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_apiuser_username ON public.apiuser USING btree (username);


--
-- Name: idx_app_settings_type; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_app_settings_type ON public.app_settings USING btree (value_type);


--
-- Name: idx_asset_item_assigned_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asset_item_assigned_user ON public.asset_item USING btree (assigned_to_user_idxno);


--
-- Name: idx_asset_item_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asset_item_company ON public.asset_item USING btree (company_id);


--
-- Name: idx_asset_item_data_quality; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asset_item_data_quality ON public.asset_item USING btree (data_quality);


--
-- Name: idx_asset_item_history_asset; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asset_item_history_asset ON public.asset_item_history USING btree (asset_id, created_at DESC);


--
-- Name: idx_asset_item_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asset_item_status ON public.asset_item USING btree (status);


--
-- Name: idx_asset_item_type; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asset_item_type ON public.asset_item USING btree (asset_type);


--
-- Name: idx_audit_log_station_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_audit_log_station_company ON public.audit_log USING btree (station_id, company_id);


--
-- Name: idx_chart_of_accounts_type_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_chart_of_accounts_type_active ON public.chart_of_accounts USING btree (type, is_active);


--
-- Name: idx_companies_alias; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_companies_alias ON public.companies USING btree (alias);


--
-- Name: idx_companies_code; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_companies_code ON public.companies USING btree (code);


--
-- Name: idx_companies_custom_domain; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_companies_custom_domain ON public.companies USING btree (custom_domain);


--
-- Name: idx_companies_subdomain; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_companies_subdomain ON public.companies USING btree (subdomain);


--
-- Name: idx_companies_subdomain_lower; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX idx_companies_subdomain_lower ON public.companies USING btree (lower((subdomain)::text)) WHERE (subdomain IS NOT NULL);


--
-- Name: idx_credits_customer; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_credits_customer ON public.service_credits USING btree (customer_idxno);


--
-- Name: idx_credits_outage; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_credits_outage ON public.service_credits USING btree (outage_id);


--
-- Name: idx_customer_devices_customer_idxno; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_customer_devices_customer_idxno ON public.customer_devices USING btree (customer_idxno);


--
-- Name: idx_customer_devices_name_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_customer_devices_name_trgm ON public.customer_devices USING gin (device_name public.gin_trgm_ops);


--
-- Name: idx_customer_devices_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_customer_devices_status ON public.customer_devices USING btree (status);


--
-- Name: idx_customer_notes_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_customer_notes_company ON public.customer_notes USING btree (company_id);


--
-- Name: idx_customer_notes_customer; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_customer_notes_customer ON public.customer_notes USING btree (customer_idxno);


--
-- Name: idx_customers_company_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_customers_company_id ON public.customers USING btree (company_id);


--
-- Name: idx_customers_station_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_customers_station_company ON public.customers USING btree (station_id, company_id);


--
-- Name: idx_customers_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_customers_username ON public.customers USING btree (username);


--
-- Name: idx_entitlements_customer; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_entitlements_customer ON public.service_entitlements USING btree (customer_id);


--
-- Name: idx_entitlements_dates; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_entitlements_dates ON public.service_entitlements USING btree (starts_at, expires_at);


--
-- Name: idx_entitlements_order; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_entitlements_order ON public.service_entitlements USING btree (service_order_id);


--
-- Name: idx_entitlements_router_mac; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_entitlements_router_mac ON public.service_entitlements USING btree (router_id, mac_address);


--
-- Name: idx_entitlements_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_entitlements_status ON public.service_entitlements USING btree (status);


--
-- Name: idx_expenses_category; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_expenses_category ON public.expenses USING btree (category);


--
-- Name: idx_expenses_category_expense_date; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_expenses_category_expense_date ON public.expenses USING btree (category, expense_date);


--
-- Name: idx_expenses_company_station; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_expenses_company_station ON public.expenses USING btree (company_id, station_id);


--
-- Name: idx_expenses_date; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_expenses_date ON public.expenses USING btree (expense_date);


--
-- Name: idx_expenses_date_category; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_expenses_date_category ON public.expenses USING btree (expense_date, category);


--
-- Name: idx_expenses_expense_date; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_expenses_expense_date ON public.expenses USING btree (expense_date);


--
-- Name: idx_expenses_id; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX idx_expenses_id ON public.expenses USING btree (id);


--
-- Name: idx_expenses_station_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_expenses_station_company ON public.expenses USING btree (station_id, company_id);


--
-- Name: idx_expenses_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_expenses_status ON public.expenses USING btree (status);


--
-- Name: idx_expenses_vendor; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_expenses_vendor ON public.expenses USING btree (vendor_name);


--
-- Name: idx_gateway_events_checkout; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_gateway_events_checkout ON public.payment_gateway_events USING btree (checkout_request_id);


--
-- Name: idx_gateway_events_receipt; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_gateway_events_receipt ON public.payment_gateway_events USING btree (receipt_number);


--
-- Name: idx_gateway_events_receipt_unique; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX idx_gateway_events_receipt_unique ON public.payment_gateway_events USING btree (receipt_number) WHERE (receipt_number IS NOT NULL);


--
-- Name: idx_hotspot_billing_voucher; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hotspot_billing_voucher ON public.hotspot_billing_events USING btree (voucher_code);


--
-- Name: idx_hotspot_session_device_created; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hotspot_session_device_created ON public.hotspot_session USING btree (device_id, created_at DESC);


--
-- Name: idx_hotspot_session_mac_address; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hotspot_session_mac_address ON public.hotspot_session USING btree (mac_address);


--
-- Name: idx_hotspot_session_redeemed_at; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hotspot_session_redeemed_at ON public.hotspot_session USING btree (redeemed_at);


--
-- Name: idx_hotspot_session_station_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hotspot_session_station_company ON public.hotspot_session USING btree (station_id, company_id);


--
-- Name: idx_hotspot_session_status_created; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hotspot_session_status_created ON public.hotspot_session USING btree (session_status, created_at DESC);


--
-- Name: idx_hotspot_session_voucher_batch_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hotspot_session_voucher_batch_id ON public.hotspot_session USING btree (voucher_batch_id);


--
-- Name: idx_hotspot_session_voucher_code; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hotspot_session_voucher_code ON public.hotspot_session USING btree (voucher_code);


--
-- Name: idx_hs_client_phone; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hs_client_phone ON public.hotspot_session USING btree (client_phone);


--
-- Name: idx_hs_expires; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hs_expires ON public.hotspot_session USING btree (expires_at);


--
-- Name: idx_hs_mac; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hs_mac ON public.hotspot_session USING btree (mac_address);


--
-- Name: idx_hs_mpesa_ref; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hs_mpesa_ref ON public.hotspot_session USING btree (mpesa_reference);


--
-- Name: idx_hs_payer_phone; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hs_payer_phone ON public.hotspot_session USING btree (payer_phone);


--
-- Name: idx_hs_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_hs_status ON public.hotspot_session USING btree (session_status);


--
-- Name: idx_intents_checkout_request; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_intents_checkout_request ON public.payment_intents USING btree (checkout_request_id);


--
-- Name: idx_intents_mac; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_intents_mac ON public.payment_intents USING btree (mac_address);


--
-- Name: idx_intents_order; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_intents_order ON public.payment_intents USING btree (service_order_id);


--
-- Name: idx_investor_portal_sessions_investor_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_investor_portal_sessions_investor_id ON public.investor_portal_sessions USING btree (investor_id);


--
-- Name: idx_investor_portal_sessions_token; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_investor_portal_sessions_token ON public.investor_portal_sessions USING btree (token);


--
-- Name: idx_invoices_company_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_invoices_company_id ON public.invoices USING btree (company_id);


--
-- Name: idx_invoices_company_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_invoices_company_status ON public.invoices USING btree (company_id, status);


--
-- Name: idx_invoices_customer; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_invoices_customer ON public.invoices USING btree (customer_id);


--
-- Name: idx_invoices_customer_idxno; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_invoices_customer_idxno ON public.invoices USING btree (customer_idxno);


--
-- Name: idx_invoices_due_date; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_invoices_due_date ON public.invoices USING btree (due_date);


--
-- Name: idx_jwt_blacklist_expiry; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_jwt_blacklist_expiry ON public.jwt_blacklist USING btree (expires_at);


--
-- Name: idx_jwt_blacklist_token; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_jwt_blacklist_token ON public.jwt_blacklist USING btree (token);


--
-- Name: idx_location_region; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_location_region ON public.locations USING btree (region_idxno);


--
-- Name: idx_locations_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_locations_company ON public.locations USING btree (company_id);


--
-- Name: idx_mac_history_mac; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_mac_history_mac ON public.device_mac_history USING btree (mac_address);


--
-- Name: idx_mac_history_phone; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_mac_history_phone ON public.device_mac_history USING btree (phone_number);


--
-- Name: idx_mpesa_reconciliation_date_outcome; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_mpesa_reconciliation_date_outcome ON public.mpesa_reconciliation_entry USING btree (reconciliation_date, outcome);


--
-- Name: idx_mpesa_reconciliation_outcome_resolved; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_mpesa_reconciliation_outcome_resolved ON public.mpesa_reconciliation_entry USING btree (outcome, resolved);


--
-- Name: idx_mpesa_status_audit_checkout; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_mpesa_status_audit_checkout ON public.mpesa_transaction_status_audit USING btree (checkout_request_id);


--
-- Name: idx_mpesa_status_audit_created; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_mpesa_status_audit_created ON public.mpesa_transaction_status_audit USING btree (created_at);


--
-- Name: idx_mpesa_status_audit_receipt; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_mpesa_status_audit_receipt ON public.mpesa_transaction_status_audit USING btree (receipt_no);


--
-- Name: idx_net_packages_company_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_net_packages_company_id ON public.net_packages USING btree (company_id);


--
-- Name: idx_net_packages_idle_timeout; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_net_packages_idle_timeout ON public.net_packages USING btree (idle_timeout_seconds) WHERE (idle_timeout_seconds IS NOT NULL);


--
-- Name: idx_network_device_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_device_company ON public.network_device USING btree (company_id);


--
-- Name: idx_network_device_ip; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_device_ip ON public.network_device USING btree (ip_address);


--
-- Name: idx_network_device_name_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_device_name_trgm ON public.network_device USING gin (name public.gin_trgm_ops);


--
-- Name: idx_network_device_station; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_device_station ON public.network_device USING btree (station_id);


--
-- Name: idx_network_device_station_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_device_station_company ON public.network_device USING btree (station_id, company_id);


--
-- Name: idx_network_device_tunnel_port; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_device_tunnel_port ON public.network_device USING btree (winbox_tunnel_port);


--
-- Name: idx_network_device_vpn; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_device_vpn ON public.network_device USING btree (vpn_ip);


--
-- Name: idx_network_ip_pool_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_ip_pool_company ON public.network_ip_pool USING btree (company_id);


--
-- Name: idx_network_ip_pool_device; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_ip_pool_device ON public.network_ip_pool USING btree (network_device_id);


--
-- Name: idx_network_ip_pool_service_type; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_ip_pool_service_type ON public.network_ip_pool USING btree (service_type);


--
-- Name: idx_network_routers_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_company ON public.network_routers USING btree (company_id);


--
-- Name: idx_network_routers_cpe_mac; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_cpe_mac ON public.network_routers USING btree (cpe_mac_address);


--
-- Name: idx_network_routers_hierarchy_level; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_hierarchy_level ON public.network_routers USING btree (hierarchy_level);


--
-- Name: idx_network_routers_ip; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_ip ON public.network_routers USING btree (ip_address);


--
-- Name: idx_network_routers_management_ip; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_management_ip ON public.network_routers USING btree (management_ip);


--
-- Name: idx_network_routers_name_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_name_trgm ON public.network_routers USING gin (name public.gin_trgm_ops);


--
-- Name: idx_network_routers_node_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_node_status ON public.network_routers USING btree (node_status);


--
-- Name: idx_network_routers_parent_role; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_parent_role ON public.network_routers USING btree (parent_mikrotik_id, router_role);


--
-- Name: idx_network_routers_parent_router; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_parent_router ON public.network_routers USING btree (parent_router_id);


--
-- Name: idx_network_routers_path; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_path ON public.network_routers USING btree (path);


--
-- Name: idx_network_routers_root_router; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_root_router ON public.network_routers USING btree (root_router_id);


--
-- Name: idx_network_routers_vpn; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_network_routers_vpn ON public.network_routers USING btree (vpn_ip);


--
-- Name: idx_orders_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_orders_company ON public.service_orders USING btree (company_id);


--
-- Name: idx_orders_customer; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_orders_customer ON public.service_orders USING btree (customer_id);


--
-- Name: idx_orders_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_orders_status ON public.service_orders USING btree (status);


--
-- Name: idx_orphaned_mpesa_callbacks_unmatched; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_orphaned_mpesa_callbacks_unmatched ON public.orphaned_mpesa_callbacks USING btree (payer_phone, received_at) WHERE ((match_state IS NULL) AND (result_code = 0));


--
-- Name: idx_otp_email; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_otp_email ON public.otp_tokens USING btree (email);


--
-- Name: idx_outages_dates; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_outages_dates ON public.network_outages USING btree (started_at, resolved_at);


--
-- Name: idx_outages_router; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_outages_router ON public.network_outages USING btree (router_idxno, status);


--
-- Name: idx_payment_accounts_company_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_payment_accounts_company_active ON public.payment_accounts USING btree (company_id, is_active) WHERE (is_active = true);


--
-- Name: idx_payment_accounts_company_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_payment_accounts_company_id ON public.payment_accounts USING btree (company_id);


--
-- Name: idx_payment_accounts_short_code; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_payment_accounts_short_code ON public.payment_accounts USING btree (short_code);


--
-- Name: idx_payments_account; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_payments_account ON public.payments USING btree (account_number);


--
-- Name: idx_payments_paid_at; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_payments_paid_at ON public.payments USING btree (paid_at);


--
-- Name: idx_payments_phone; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_payments_phone ON public.payments USING btree (phone_number);


--
-- Name: idx_payments_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_payments_status ON public.payments USING btree (status);


--
-- Name: idx_payments_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_payments_username ON public.payments USING btree (username);


--
-- Name: idx_postings_account_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_postings_account_time ON public.account_postings USING btree (account_code, occurred_at);


--
-- Name: idx_postings_analytics; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_postings_analytics ON public.account_postings USING btree (company_id, station_id, router_id, investor_id);


--
-- Name: idx_postings_customer; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_postings_customer ON public.account_postings USING btree (customer_id, occurred_at);


--
-- Name: idx_ppoe_payments_checkout_request_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ppoe_payments_checkout_request_id ON public.pppoe_payments USING btree (checkout_request_id);


--
-- Name: idx_pppoe_accounts_customer_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_accounts_customer_id ON public.pppoe_accounts USING btree (customer_id);


--
-- Name: idx_pppoe_accounts_station_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_accounts_station_id ON public.pppoe_accounts USING btree (station_id);


--
-- Name: idx_pppoe_accounts_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_accounts_status ON public.pppoe_accounts USING btree (status);


--
-- Name: idx_pppoe_accounts_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_accounts_username ON public.pppoe_accounts USING btree (username);


--
-- Name: idx_pppoe_chk_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_chk_id ON public.pppoe_payments USING btree (checkout_request_id);


--
-- Name: idx_pppoe_packages_idle_timeout; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_packages_idle_timeout ON public.pppoe_packages USING btree (idle_timeout_seconds) WHERE (idle_timeout_seconds IS NOT NULL);


--
-- Name: idx_pppoe_payments_account_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_payments_account_id ON public.pppoe_payments USING btree (account_id);


--
-- Name: idx_pppoe_payments_account_id_legacy_bigint; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_payments_account_id_legacy_bigint ON public.pppoe_payments USING btree (account_id_legacy_bigint);


--
-- Name: idx_pppoe_payments_checkout_request_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_payments_checkout_request_id ON public.pppoe_payments USING btree (checkout_request_id);


--
-- Name: idx_pppoe_payments_checkout_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_payments_checkout_trgm ON public.pppoe_payments USING gin (checkout_request_id public.gin_trgm_ops);


--
-- Name: idx_pppoe_payments_mpesa_receipt; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_payments_mpesa_receipt ON public.pppoe_payments USING btree (mpesa_receipt);


--
-- Name: idx_pppoe_payments_payment_channel; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_payments_payment_channel ON public.pppoe_payments USING btree (payment_channel);


--
-- Name: idx_pppoe_payments_receipt_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_payments_receipt_trgm ON public.pppoe_payments USING gin (mpesa_receipt public.gin_trgm_ops);


--
-- Name: idx_pppoe_payments_reconciliation; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_payments_reconciliation ON public.pppoe_payments USING btree (status, created_at);


--
-- Name: idx_pppoe_radius_logs_action; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_radius_logs_action ON public.pppoe_radius_logs USING btree (action);


--
-- Name: idx_pppoe_radius_logs_created_at; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_radius_logs_created_at ON public.pppoe_radius_logs USING btree (created_at);


--
-- Name: idx_pppoe_radius_logs_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_radius_logs_username ON public.pppoe_radius_logs USING btree (username);


--
-- Name: idx_pppoe_subscriptions_customer_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_subscriptions_customer_status ON public.pppoe_subscriptions USING btree (customer_id, status);


--
-- Name: idx_pppoe_subscriptions_expiry_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_pppoe_subscriptions_expiry_status ON public.pppoe_subscriptions USING btree (expiry_date, status);


--
-- Name: idx_provisioning_sessions_device; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_provisioning_sessions_device ON public.provisioning_sessions USING btree (device_id);


--
-- Name: idx_provisioning_sessions_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_provisioning_sessions_status ON public.provisioning_sessions USING btree (status);


--
-- Name: idx_provisioning_sessions_token; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_provisioning_sessions_token ON public.provisioning_sessions USING btree (session_token_id);


--
-- Name: idx_radacct_acctsessionid; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_radacct_acctsessionid ON public.radacct USING btree (acctsessionid);


--
-- Name: idx_radacct_active_cpe; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_radacct_active_cpe ON public.radacct USING btree (callingstationid) WHERE ((acctstoptime IS NULL) AND (callingstationid IS NOT NULL) AND ((callingstationid)::text <> ''::text));


--
-- Name: idx_radacct_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_radacct_username ON public.radacct USING btree (username);


--
-- Name: idx_radcheck_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_radcheck_username ON public.radcheck USING btree (username);


--
-- Name: idx_radcheck_username_attribute; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX idx_radcheck_username_attribute ON public.radcheck USING btree (username, attribute);


--
-- Name: idx_radreply_user_attr; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_radreply_user_attr ON public.radreply USING btree (username, attribute);


--
-- Name: idx_radreply_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_radreply_username ON public.radreply USING btree (username);


--
-- Name: idx_radusergroup_username_groupname_priority; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX idx_radusergroup_username_groupname_priority ON public.radusergroup USING btree (username, groupname, priority);


--
-- Name: idx_refunds_company_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_refunds_company_id ON public.refunds USING btree (company_id);


--
-- Name: idx_refunds_customer_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_refunds_customer_id ON public.refunds USING btree (customer_id);


--
-- Name: idx_refunds_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_refunds_status ON public.refunds USING btree (status);


--
-- Name: idx_router_station; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_router_station ON public.network_routers USING btree (station_idxno);


--
-- Name: idx_service_entitlements_sweep; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_service_entitlements_sweep ON public.service_entitlements USING btree (status, expires_at);


--
-- Name: idx_sessions_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sessions_username ON public.sessions USING btree (username);


--
-- Name: idx_sms_messages_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sms_messages_company ON public.sms_messages USING btree (company_id);


--
-- Name: idx_sms_messages_customer; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sms_messages_customer ON public.sms_messages USING btree (customer_idxno);


--
-- Name: idx_snapshot_router_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_snapshot_router_time ON public.router_health_snapshots USING btree (router_id, created_at DESC);


--
-- Name: idx_statements_company_station; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_statements_company_station ON public.statements USING btree (company_id, station_id);


--
-- Name: idx_statements_customer; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_statements_customer ON public.statements USING btree (customer_id);


--
-- Name: idx_statements_customer_created_at; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_statements_customer_created_at ON public.statements USING btree (customer_id, created_at DESC);


--
-- Name: idx_statements_customer_idxno; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_statements_customer_idxno ON public.statements USING btree (customer_idxno);


--
-- Name: idx_statements_date; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_statements_date ON public.statements USING btree (statement_date);


--
-- Name: idx_statements_dates; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_statements_dates ON public.statements USING btree (start_date, end_date);


--
-- Name: idx_statements_station_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_statements_station_company ON public.statements USING btree (station_id, company_id);


--
-- Name: idx_station_location; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_station_location ON public.stations USING btree (location_idxno);


--
-- Name: idx_subscribers_station_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_subscribers_station_company ON public.subscribers USING btree (station_id, company_id);


--
-- Name: idx_sysparams_cat; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sysparams_cat ON public.sys_parameters USING btree (param_cat);


--
-- Name: idx_sysparams_visible; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sysparams_visible ON public.sys_parameters USING btree (param_cat, visible);


--
-- Name: idx_ticket_comments_ticket_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ticket_comments_ticket_id ON public.ticket_comments USING btree (ticket_id);


--
-- Name: idx_tickets_number_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_tickets_number_trgm ON public.tickets USING gin (ticket_number public.gin_trgm_ops);


--
-- Name: idx_tickets_priority; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_tickets_priority ON public.tickets USING btree (priority);


--
-- Name: idx_tickets_sla_deadline; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_tickets_sla_deadline ON public.tickets USING btree (sla_deadline);


--
-- Name: idx_tickets_station_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_tickets_station_company ON public.tickets USING btree (station_id, company_id);


--
-- Name: idx_tickets_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_tickets_status ON public.tickets USING btree (status);


--
-- Name: idx_tickets_ticket_number; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_tickets_ticket_number ON public.tickets USING btree (ticket_number);


--
-- Name: idx_tickets_title_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_tickets_title_trgm ON public.tickets USING gin (title public.gin_trgm_ops);


--
-- Name: idx_triger_chk_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_triger_chk_id ON public.trigger_payments USING btree (checkout_request_id);


--
-- Name: idx_triger_payments_customer; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_triger_payments_customer ON public.trigger_payments USING btree (customer_number);


--
-- Name: idx_triger_payments_customer_datecreated; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_triger_payments_customer_datecreated ON public.trigger_payments USING btree (customer_number, datecreated);


--
-- Name: idx_triger_payments_package; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_triger_payments_package ON public.trigger_payments USING btree (package_id);


--
-- Name: idx_trigger_payments_awaiting_provisioning; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_awaiting_provisioning ON public.trigger_payments USING btree (settled_at) WHERE ((issuccessfull = true) AND (provisioned_at IS NULL));


--
-- Name: idx_trigger_payments_checkout_request_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_checkout_request_id ON public.trigger_payments USING btree (checkout_request_id);


--
-- Name: idx_trigger_payments_checkout_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_checkout_trgm ON public.trigger_payments USING gin (checkout_request_id public.gin_trgm_ops);


--
-- Name: idx_trigger_payments_company_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_company_id ON public.trigger_payments USING btree (company_id);


--
-- Name: idx_trigger_payments_cust_nbr; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_cust_nbr ON public.trigger_payments USING btree (customer_number);


--
-- Name: idx_trigger_payments_customer_date; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_customer_date ON public.trigger_payments USING btree (customer_id, datecreated);


--
-- Name: idx_trigger_payments_customer_datecreated; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_customer_datecreated ON public.trigger_payments USING btree (customer_number, datecreated);


--
-- Name: idx_trigger_payments_initiation_unknown; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_initiation_unknown ON public.trigger_payments USING btree (datecreated) WHERE (((status)::text = 'INITIATION_UNKNOWN'::text) AND (checkout_request_id IS NULL));


--
-- Name: idx_trigger_payments_mpesa_receipt; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_mpesa_receipt ON public.trigger_payments USING btree (mpesa_receipt);


--
-- Name: idx_trigger_payments_open_by_mac; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_open_by_mac ON public.trigger_payments USING btree (mac_address, datecreated) WHERE (issuccessfull IS NOT TRUE);


--
-- Name: idx_trigger_payments_receipt_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_receipt_trgm ON public.trigger_payments USING gin (mpesa_receipt public.gin_trgm_ops);


--
-- Name: idx_trigger_payments_router_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_router_id ON public.trigger_payments USING btree (router_id);


--
-- Name: idx_trigger_payments_station_code; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_station_code ON public.trigger_payments USING btree (station_code);


--
-- Name: idx_trigger_payments_station_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trigger_payments_station_id ON public.trigger_payments USING btree (station_id);


--
-- Name: idx_users_investor; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_users_investor ON public.users USING btree (investor_id);


--
-- Name: idx_users_name_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_users_name_trgm ON public.users USING gin (((((((fname)::text || ' '::text) || (COALESCE(middle_name, ''::character varying))::text) || ' '::text) || (COALESCE(other_name, ''::character varying))::text)) public.gin_trgm_ops);


--
-- Name: idx_users_phone_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_users_phone_trgm ON public.users USING gin (phone_number public.gin_trgm_ops);


--
-- Name: idx_users_region; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_users_region ON public.users USING btree (region_id);


--
-- Name: idx_users_station_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_users_station_company ON public.users USING btree (station_id, company_id);


--
-- Name: idx_voucher_batches_company; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_voucher_batches_company ON public.voucher_batches USING btree (company_id);


--
-- Name: idx_voucher_batches_session_batch_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_voucher_batches_session_batch_id ON public.voucher_batches USING btree (session_batch_id);


--
-- Name: idx_write_offs_company_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_write_offs_company_id ON public.write_offs USING btree (company_id);


--
-- Name: idx_write_offs_customer_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_write_offs_customer_id ON public.write_offs USING btree (customer_id);


--
-- Name: idx_write_offs_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_write_offs_status ON public.write_offs USING btree (status);


--
-- Name: nas_nasname; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX nas_nasname ON public.nas USING btree (nasname);


--
-- Name: radacct_acctsessionid; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_acctsessionid ON public.radacct USING btree (acctsessionid);


--
-- Name: radacct_acctstarttime; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_acctstarttime ON public.radacct USING btree (acctstarttime);


--
-- Name: radacct_acctstoptime; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_acctstoptime ON public.radacct USING btree (acctstoptime);


--
-- Name: radacct_acctuniqueid; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_acctuniqueid ON public.radacct USING btree (acctuniqueid);


--
-- Name: radacct_active_session_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_active_session_idx ON public.radacct USING btree (acctuniqueid) WHERE (acctstoptime IS NULL);


--
-- Name: radacct_bulk_close; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_bulk_close ON public.radacct USING btree (nasipaddress, acctstarttime) WHERE (acctstoptime IS NULL);


--
-- Name: radacct_nasip_stop_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_nasip_stop_idx ON public.radacct USING btree (nasipaddress, acctstoptime);


--
-- Name: radacct_nasipaddress; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_nasipaddress ON public.radacct USING btree (nasipaddress);


--
-- Name: radacct_start_user_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_start_user_idx ON public.radacct USING btree (acctstarttime, username);


--
-- Name: radacct_stop_start_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_stop_start_idx ON public.radacct USING btree (acctstoptime, acctstarttime);


--
-- Name: radacct_updatetime_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_updatetime_idx ON public.radacct USING btree (acctupdatetime);


--
-- Name: radacct_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radacct_username ON public.radacct USING btree (username);


--
-- Name: radcheck_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radcheck_username ON public.radcheck USING btree (username, attribute);


--
-- Name: radcheck_username_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radcheck_username_idx ON public.radcheck USING btree (username);


--
-- Name: radgroupcheck_groupname; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radgroupcheck_groupname ON public.radgroupcheck USING btree (groupname, attribute);


--
-- Name: radgroupreply_groupname; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radgroupreply_groupname ON public.radgroupreply USING btree (groupname, attribute);


--
-- Name: radpostauth_authdate; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radpostauth_authdate ON public.radpostauth USING btree (authdate);


--
-- Name: radpostauth_class_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radpostauth_class_idx ON public.radpostauth USING btree (class);


--
-- Name: radpostauth_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radpostauth_username ON public.radpostauth USING btree (username);


--
-- Name: radpostauth_username_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radpostauth_username_idx ON public.radpostauth USING btree (username);


--
-- Name: radreply_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radreply_username ON public.radreply USING btree (username, attribute);


--
-- Name: radreply_username_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radreply_username_idx ON public.radreply USING btree (username);


--
-- Name: radusergroup_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX radusergroup_username ON public.radusergroup USING btree (username);


--
-- Name: uq_apiuser_username; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_apiuser_username ON public.apiuser USING btree (username);


--
-- Name: uq_asset_item_asset_tag_ci; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_asset_item_asset_tag_ci ON public.asset_item USING btree (lower(btrim((asset_tag)::text)));


--
-- Name: uq_asset_item_serial_number_ci; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_asset_item_serial_number_ci ON public.asset_item USING btree (lower(btrim((serial_number)::text))) WHERE (serial_number IS NOT NULL);


--
-- Name: uq_companies_code; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_companies_code ON public.companies USING btree (code);


--
-- Name: uq_company_station_outage_policy; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_company_station_outage_policy ON public.session_accounting_policies USING btree (company_id, COALESCE(station_id, '__ALL__'::character varying));


--
-- Name: uq_customer_devices_mac; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_customer_devices_mac ON public.customer_devices USING btree (mac_address);


--
-- Name: uq_customers_customer_id; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_customers_customer_id ON public.customers USING btree (customer_id);


--
-- Name: uq_hotspot_session_compensation_payment; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_hotspot_session_compensation_payment ON public.hotspot_session USING btree (payment_id) WHERE ((voucher_type)::text = 'COMPENSATION'::text);


--
-- Name: uq_investor_period; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_investor_period ON public.investor_billing_snapshots USING btree (company_id, investor_id, period_year_month);


--
-- Name: uq_net_packages_company_package_name; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_net_packages_company_package_name ON public.net_packages USING btree (company_id, lower((package_name)::text));


--
-- Name: uq_payment_accounts_default_active; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_payment_accounts_default_active ON public.payment_accounts USING btree (company_id, account_type) WHERE ((is_default = true) AND (is_active = true));


--
-- Name: uq_pppoe_payments_checkout_request_id; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_pppoe_payments_checkout_request_id ON public.pppoe_payments USING btree (checkout_request_id) WHERE (checkout_request_id IS NOT NULL);


--
-- Name: uq_sys_parameters_param_code; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_sys_parameters_param_code ON public.sys_parameters USING btree (param_code) WHERE (param_code IS NOT NULL);


--
-- Name: uq_triger_payments_mpesa_receipt; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_triger_payments_mpesa_receipt ON public.trigger_payments USING btree (mpesa_receipt) WHERE (mpesa_receipt IS NOT NULL);


--
-- Name: uq_trigger_payments_checkout_request_id; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_trigger_payments_checkout_request_id ON public.trigger_payments USING btree (checkout_request_id) WHERE (checkout_request_id IS NOT NULL);


--
-- Name: uq_trigger_payments_id; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_trigger_payments_id ON public.trigger_payments USING btree (id);


--
-- Name: uq_trigger_payments_idempotency; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_trigger_payments_idempotency ON public.trigger_payments USING btree (idempotency_key) WHERE (idempotency_key IS NOT NULL);


--
-- Name: uq_trigger_payments_mpesa_receipt; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_trigger_payments_mpesa_receipt ON public.trigger_payments USING btree (mpesa_receipt) WHERE (mpesa_receipt IS NOT NULL);


--
-- Name: uq_trigger_payments_session_open; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_trigger_payments_session_open ON public.trigger_payments USING btree (session_id) WHERE ((status)::text = ANY (ARRAY[('INITIATING'::character varying)::text, ('PENDING_USER_PIN'::character varying)::text]));


--
-- Name: uq_trigger_payments_transaction_reference; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_trigger_payments_transaction_reference ON public.trigger_payments USING btree (transaction_reference) WHERE (transaction_reference IS NOT NULL);


--
-- Name: network_routers trg_network_routers_vpn_ip; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_network_routers_vpn_ip BEFORE INSERT OR UPDATE ON public.network_routers FOR EACH ROW EXECUTE FUNCTION public.trg_sync_network_routers_vpn_ip();


--
-- Name: access_services access_services_router_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.access_services
    ADD CONSTRAINT access_services_router_id_fkey FOREIGN KEY (router_id) REFERENCES public.mikrotik_routers(idxno);


--
-- Name: account_postings account_postings_account_code_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_postings
    ADD CONSTRAINT account_postings_account_code_fkey FOREIGN KEY (account_code) REFERENCES public.chart_of_accounts(code);


--
-- Name: account_postings account_postings_pppoe_package_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_postings
    ADD CONSTRAINT account_postings_pppoe_package_id_fkey FOREIGN KEY (pppoe_package_id) REFERENCES public.pppoe_packages(id);


--
-- Name: asset_item asset_item_assigned_to_user_idxno_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item
    ADD CONSTRAINT asset_item_assigned_to_user_idxno_fkey FOREIGN KEY (assigned_to_user_idxno) REFERENCES public.users(idxno);


--
-- Name: asset_item_history asset_item_history_asset_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item_history
    ADD CONSTRAINT asset_item_history_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES public.asset_item(asset_id);


--
-- Name: asset_item asset_item_linked_customer_device_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item
    ADD CONSTRAINT asset_item_linked_customer_device_id_fkey FOREIGN KEY (linked_customer_device_id) REFERENCES public.customer_devices(idxno);


--
-- Name: asset_item asset_item_linked_network_device_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item
    ADD CONSTRAINT asset_item_linked_network_device_id_fkey FOREIGN KEY (linked_network_device_id) REFERENCES public.network_device(id);


--
-- Name: asset_item asset_item_linked_network_router_idxno_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.asset_item
    ADD CONSTRAINT asset_item_linked_network_router_idxno_fkey FOREIGN KEY (linked_network_router_idxno) REFERENCES public.network_routers(idxno);


--
-- Name: chart_of_accounts chart_of_accounts_parent_code_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.chart_of_accounts
    ADD CONSTRAINT chart_of_accounts_parent_code_fkey FOREIGN KEY (parent_code) REFERENCES public.chart_of_accounts(code);


--
-- Name: customer_devices customer_devices_package_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_devices
    ADD CONSTRAINT customer_devices_package_id_fkey FOREIGN KEY (package_id) REFERENCES public.net_packages(idxno) ON DELETE SET NULL;


--
-- Name: customer_notes customer_notes_customer_idxno_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_notes
    ADD CONSTRAINT customer_notes_customer_idxno_fkey FOREIGN KEY (customer_idxno) REFERENCES public.users(idxno) ON DELETE SET NULL;


--
-- Name: customer_subscriptions customer_subscriptions_customer_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_subscriptions
    ADD CONSTRAINT customer_subscriptions_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES public.customers(idxno);


--
-- Name: customer_subscriptions customer_subscriptions_package_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_subscriptions
    ADD CONSTRAINT customer_subscriptions_package_id_fkey FOREIGN KEY (package_id) REFERENCES public.internet_packages(idxno);


--
-- Name: customer_subscriptions customer_subscriptions_router_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_subscriptions
    ADD CONSTRAINT customer_subscriptions_router_id_fkey FOREIGN KEY (router_id) REFERENCES public.mikrotik_routers(idxno);


--
-- Name: customer_subscriptions customer_subscriptions_service_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_subscriptions
    ADD CONSTRAINT customer_subscriptions_service_id_fkey FOREIGN KEY (service_id) REFERENCES public.access_services(idxno);


--
-- Name: expenses fk6fhqcptvy3w1t38qfq4a94h4q; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.expenses
    ADD CONSTRAINT fk6fhqcptvy3w1t38qfq4a94h4q FOREIGN KEY (created_by_id) REFERENCES public.users(idxno);


--
-- Name: customer_devices fk_customer_devices_customer; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.customer_devices
    ADD CONSTRAINT fk_customer_devices_customer FOREIGN KEY (customer_idxno) REFERENCES public.customers(idxno);


--
-- Name: hotspot_session fk_hotspot_session_device; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.hotspot_session
    ADD CONSTRAINT fk_hotspot_session_device FOREIGN KEY (device_id) REFERENCES public.network_device(id);


--
-- Name: investor_portal_sessions fk_investor_portal_sessions_investor; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.investor_portal_sessions
    ADD CONSTRAINT fk_investor_portal_sessions_investor FOREIGN KEY (investor_id) REFERENCES public.users(idxno);


--
-- Name: locations fk_location_region; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.locations
    ADD CONSTRAINT fk_location_region FOREIGN KEY (region_idxno) REFERENCES public.regions(idxno) ON DELETE RESTRICT;


--
-- Name: net_packages fk_net_packages_company; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.net_packages
    ADD CONSTRAINT fk_net_packages_company FOREIGN KEY (company_id) REFERENCES public.companies(code);


--
-- Name: network_routers fk_network_routers_parent_router; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_routers
    ADD CONSTRAINT fk_network_routers_parent_router FOREIGN KEY (parent_router_id) REFERENCES public.network_routers(idxno) ON DELETE SET NULL;


--
-- Name: network_routers fk_network_routers_root_router; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_routers
    ADD CONSTRAINT fk_network_routers_root_router FOREIGN KEY (root_router_id) REFERENCES public.network_routers(idxno) ON DELETE SET NULL;


--
-- Name: pppoe_subscriptions fk_pppoe_subscription_account; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_subscriptions
    ADD CONSTRAINT fk_pppoe_subscription_account FOREIGN KEY (account_id) REFERENCES public.pppoe_accounts(id) ON DELETE SET NULL;


--
-- Name: network_routers fk_router_credentials; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_routers
    ADD CONSTRAINT fk_router_credentials FOREIGN KEY (credential_id) REFERENCES public.network_credentials(id);


--
-- Name: network_routers fk_router_station; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_routers
    ADD CONSTRAINT fk_router_station FOREIGN KEY (station_idxno) REFERENCES public.stations(idxno) ON DELETE SET NULL;


--
-- Name: router_health_snapshots fk_snapshot_router; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.router_health_snapshots
    ADD CONSTRAINT fk_snapshot_router FOREIGN KEY (router_id) REFERENCES public.network_routers(idxno) ON DELETE CASCADE;


--
-- Name: stations fk_station_location; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.stations
    ADD CONSTRAINT fk_station_location FOREIGN KEY (location_idxno) REFERENCES public.locations(idxno) ON DELETE RESTRICT;


--
-- Name: tickets fk_tickets_pppoe_account; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tickets
    ADD CONSTRAINT fk_tickets_pppoe_account FOREIGN KEY (pppoe_account_id) REFERENCES public.pppoe_accounts(id);


--
-- Name: trigger_payments fk_trigger_payments_hotspot_session; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.trigger_payments
    ADD CONSTRAINT fk_trigger_payments_hotspot_session FOREIGN KEY (session_id) REFERENCES public.hotspot_session(id) ON DELETE SET NULL;


--
-- Name: pppoe_payments fkhwlhi4ddn5rk7o94rdmt63dv6; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_payments
    ADD CONSTRAINT fkhwlhi4ddn5rk7o94rdmt63dv6 FOREIGN KEY (subscription_id) REFERENCES public.pppoe_subscriptions(id);


--
-- Name: hotspot_session hotspot_session_device_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.hotspot_session
    ADD CONSTRAINT hotspot_session_device_id_fkey FOREIGN KEY (device_id) REFERENCES public.network_device(id);


--
-- Name: hotspot_vouchers hotspot_vouchers_package_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.hotspot_vouchers
    ADD CONSTRAINT hotspot_vouchers_package_id_fkey FOREIGN KEY (package_id) REFERENCES public.hotspot_packages(id);


--
-- Name: network_ip_pool network_ip_pool_network_device_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_ip_pool
    ADD CONSTRAINT network_ip_pool_network_device_id_fkey FOREIGN KEY (network_device_id) REFERENCES public.network_device(id);


--
-- Name: network_routers network_routers_parent_mikrotik_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.network_routers
    ADD CONSTRAINT network_routers_parent_mikrotik_id_fkey FOREIGN KEY (parent_mikrotik_id) REFERENCES public.network_device(id) ON DELETE SET NULL;


--
-- Name: payment_accounts payment_accounts_company_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.payment_accounts
    ADD CONSTRAINT payment_accounts_company_id_fkey FOREIGN KEY (company_id) REFERENCES public.companies(id);


--
-- Name: payment_intents payment_intents_payment_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.payment_intents
    ADD CONSTRAINT payment_intents_payment_account_id_fkey FOREIGN KEY (payment_account_id) REFERENCES public.payment_accounts(id);


--
-- Name: payment_intents payment_intents_service_order_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.payment_intents
    ADD CONSTRAINT payment_intents_service_order_id_fkey FOREIGN KEY (service_order_id) REFERENCES public.service_orders(id) ON DELETE CASCADE;


--
-- Name: pppoe_subscriptions pppoe_subscriptions_package_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pppoe_subscriptions
    ADD CONSTRAINT pppoe_subscriptions_package_id_fkey FOREIGN KEY (package_id) REFERENCES public.pppoe_packages(id);


--
-- Name: role_menu_permissions role_menu_permissions_menu_item_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.role_menu_permissions
    ADD CONSTRAINT role_menu_permissions_menu_item_id_fkey FOREIGN KEY (menu_item_id) REFERENCES public.menu_items(idxno) ON DELETE CASCADE;


--
-- Name: role_menu_permissions role_menu_permissions_role_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.role_menu_permissions
    ADD CONSTRAINT role_menu_permissions_role_id_fkey FOREIGN KEY (role_id) REFERENCES public.roles(idxno) ON DELETE CASCADE;


--
-- Name: service_credits service_credits_outage_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.service_credits
    ADD CONSTRAINT service_credits_outage_id_fkey FOREIGN KEY (outage_id) REFERENCES public.network_outages(id);


--
-- Name: service_entitlements service_entitlements_service_order_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.service_entitlements
    ADD CONSTRAINT service_entitlements_service_order_id_fkey FOREIGN KEY (service_order_id) REFERENCES public.service_orders(id);


--
-- Name: service_orders service_orders_pppoe_package_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.service_orders
    ADD CONSTRAINT service_orders_pppoe_package_id_fkey FOREIGN KEY (pppoe_package_id) REFERENCES public.pppoe_packages(id);


--
-- Name: sms_messages sms_messages_customer_idxno_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sms_messages
    ADD CONSTRAINT sms_messages_customer_idxno_fkey FOREIGN KEY (customer_idxno) REFERENCES public.users(idxno) ON DELETE SET NULL;


--
-- Name: ticket_comments ticket_comments_author_customer_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ticket_comments
    ADD CONSTRAINT ticket_comments_author_customer_id_fkey FOREIGN KEY (author_customer_id) REFERENCES public.customers(idxno);


--
-- Name: ticket_comments ticket_comments_author_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ticket_comments
    ADD CONSTRAINT ticket_comments_author_user_id_fkey FOREIGN KEY (author_user_id) REFERENCES public.users(idxno);


--
-- Name: ticket_comments ticket_comments_ticket_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ticket_comments
    ADD CONSTRAINT ticket_comments_ticket_id_fkey FOREIGN KEY (ticket_id) REFERENCES public.tickets(idxno) ON DELETE CASCADE;


--
-- Name: tickets tickets_assigned_agent_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tickets
    ADD CONSTRAINT tickets_assigned_agent_id_fkey FOREIGN KEY (assigned_agent_id) REFERENCES public.users(idxno);


--
-- Name: tickets tickets_creator_customer_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tickets
    ADD CONSTRAINT tickets_creator_customer_id_fkey FOREIGN KEY (creator_customer_id) REFERENCES public.customers(idxno);


--
-- Name: tickets tickets_creator_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tickets
    ADD CONSTRAINT tickets_creator_user_id_fkey FOREIGN KEY (creator_user_id) REFERENCES public.users(idxno);


--
-- Name: tickets tickets_customer_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tickets
    ADD CONSTRAINT tickets_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES public.customers(idxno);


--
-- Name: tickets tickets_router_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tickets
    ADD CONSTRAINT tickets_router_id_fkey FOREIGN KEY (router_id) REFERENCES public.network_routers(idxno);


--
-- PostgreSQL database dump complete
--


