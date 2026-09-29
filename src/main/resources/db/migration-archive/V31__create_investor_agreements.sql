CREATE TABLE IF NOT EXISTS investor_agreements (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    agreement_code VARCHAR(50) UNIQUE NOT NULL,
    company_id UUID NOT NULL,
    investor_id UUID NOT NULL,
    name VARCHAR(120) NOT NULL,
    effective_start_date DATE NOT NULL,
    effective_end_date DATE,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS revenue_share_rules (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    agreement_id UUID NOT NULL,
    service_type VARCHAR(20) NOT NULL,
    calculation_basis VARCHAR(40) NOT NULL,
    rate_value NUMERIC(19,4) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'KES',
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS router_ownership_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    router_id BIGINT NOT NULL,
    investor_id UUID NOT NULL,
    agreement_id UUID,
    start_date TIMESTAMP NOT NULL,
    end_date TIMESTAMP,
    notes TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
