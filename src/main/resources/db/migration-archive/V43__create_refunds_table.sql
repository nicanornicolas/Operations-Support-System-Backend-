CREATE TABLE refunds (
    id UUID PRIMARY KEY,
    customer_id UUID NOT NULL,
    amount DECIMAL(19,2) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    account_code VARCHAR(50),
    station_id VARCHAR(50),
    company_id VARCHAR(50),
    created_at TIMESTAMP NOT NULL,
    processed_at TIMESTAMP
);

CREATE INDEX idx_refunds_customer_id ON refunds(customer_id);
CREATE INDEX idx_refunds_company_id ON refunds(company_id);
CREATE INDEX idx_refunds_status ON refunds(status);
