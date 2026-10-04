-- =============================================================================
-- Migration: V33__create_outage_tables.sql
-- Description: Creates network_outages, session_accounting_policies,
--              and service_credits tables for NOC outage compensation math.
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS "pgcrypto";

CREATE TABLE IF NOT EXISTS network_outages (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    router_id BIGINT NOT NULL,
    station_id BIGINT,
    started_at TIMESTAMP NOT NULL,
    ended_at TIMESTAMP,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_outages_router ON network_outages(router_id, status);
CREATE INDEX IF NOT EXISTS idx_outages_dates ON network_outages(started_at, ended_at);

CREATE TABLE IF NOT EXISTS session_accounting_policies (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id UUID NOT NULL,
    outage_policy VARCHAR(30) NOT NULL DEFAULT 'PAUSE',
    is_default BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_company_outage_policy ON session_accounting_policies(company_id);

CREATE TABLE IF NOT EXISTS service_credits (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id BIGINT NOT NULL,
    outage_id UUID REFERENCES network_outages(id),
    company_id UUID NOT NULL,
    amount NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    bonus_time_minutes INTEGER DEFAULT 0,
    reason TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_credits_customer ON service_credits(customer_id);
CREATE INDEX IF NOT EXISTS idx_credits_outage ON service_credits(outage_id);
