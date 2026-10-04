CREATE TABLE IF NOT EXISTS investor_billing_snapshots (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    snapshot_number VARCHAR(50) UNIQUE NOT NULL,
    company_id UUID NOT NULL,
    investor_id UUID NOT NULL,
    period_year_month VARCHAR(7) NOT NULL,
    hotspot_gross_revenue NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    hotspot_maintenance_fee NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    active_pppoe_subscribers INTEGER NOT NULL DEFAULT 0,
    pppoe_maintenance_fee NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    total_maintenance_due NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    finalized_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_investor_period 
    ON investor_billing_snapshots(company_id, investor_id, period_year_month);
