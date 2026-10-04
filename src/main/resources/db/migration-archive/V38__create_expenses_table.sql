-- Create expenses table for finance module
CREATE TABLE IF NOT EXISTS expenses (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    amount NUMERIC(19,2) NOT NULL,
    description VARCHAR(255) NOT NULL,
    category VARCHAR(30) NOT NULL,
    expense_type VARCHAR(100) NOT NULL,
    currency VARCHAR(10) DEFAULT 'KES',
    tax NUMERIC(19,2) DEFAULT 0.00,
    status VARCHAR(30) DEFAULT 'PENDING',
    payment_method VARCHAR(50) DEFAULT 'CASH',
    expense_date DATE NOT NULL,
    receipt_url TEXT,
    created_by_id UUID,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP,
    station_id VARCHAR(50),
    company_id VARCHAR(50)
);

-- Create indexes for expenses table
CREATE INDEX IF NOT EXISTS idx_expenses_date_category ON expenses(expense_date, category);
CREATE INDEX IF NOT EXISTS idx_expenses_company_station ON expenses(company_id, station_id);
CREATE INDEX IF NOT EXISTS idx_expenses_status ON expenses(status);
