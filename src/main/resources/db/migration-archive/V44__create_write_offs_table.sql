CREATE TABLE write_offs (
    id UUID PRIMARY KEY,
    customer_id UUID NOT NULL,
    amount DECIMAL(19,2) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    account_code VARCHAR(50) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    station_id VARCHAR(50),
    company_id VARCHAR(50),
    created_at TIMESTAMP NOT NULL,
    processed_at TIMESTAMP
);

CREATE INDEX idx_write_offs_customer_id ON write_offs(customer_id);
CREATE INDEX idx_write_offs_company_id ON write_offs(company_id);
CREATE INDEX idx_write_offs_status ON write_offs(status);
