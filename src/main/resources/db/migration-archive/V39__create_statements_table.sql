-- Create statements table for finance module
CREATE TABLE IF NOT EXISTS statements (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id UUID NOT NULL,
    customer_idxno BIGINT,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    pdf_url TEXT,
    total_charges NUMERIC(19,2) DEFAULT 0.00,
    total_payments NUMERIC(19,2) DEFAULT 0.00,
    balance_due NUMERIC(19,2) DEFAULT 0.00,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    station_id VARCHAR(50),
    company_id VARCHAR(50)
);

-- Create indexes for statements table
CREATE INDEX IF NOT EXISTS idx_statements_customer ON statements(customer_id);
CREATE INDEX IF NOT EXISTS idx_statements_customer_idxno ON statements(customer_idxno);
CREATE INDEX IF NOT EXISTS idx_statements_company_station ON statements(company_id, station_id);
CREATE INDEX IF NOT EXISTS idx_statements_dates ON statements(start_date, end_date);
