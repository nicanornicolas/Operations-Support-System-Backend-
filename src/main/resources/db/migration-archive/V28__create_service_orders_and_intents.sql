-- Create extension for UUID generation if not exists
CREATE EXTENSION IF NOT EXISTS "pgcrypto";

-- Create service_orders table
CREATE TABLE IF NOT EXISTS service_orders (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_number VARCHAR(50) UNIQUE NOT NULL,
    customer_id BIGINT NOT NULL,
    package_id BIGINT NOT NULL,
    amount NUMERIC(19,2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'KES',
    service_type VARCHAR(20) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PAYMENT_PENDING',
    company_id UUID NOT NULL,
    station_id BIGINT,
    router_id BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP
);

-- Indexes for service_orders
CREATE INDEX IF NOT EXISTS idx_orders_customer ON service_orders(customer_id);
CREATE INDEX IF NOT EXISTS idx_orders_status ON service_orders(status);
CREATE INDEX IF NOT EXISTS idx_orders_company ON service_orders(company_id);

-- Create payment_intents table
CREATE TABLE IF NOT EXISTS payment_intents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    service_order_id UUID NOT NULL REFERENCES service_orders(id) ON DELETE CASCADE,
    company_id UUID NOT NULL,
    payment_account_id UUID NOT NULL REFERENCES payment_accounts(id),
    merchant_request_id VARCHAR(100),
    checkout_request_id VARCHAR(100) UNIQUE,
    amount NUMERIC(19,2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'KES',
    phone_number VARCHAR(30) NOT NULL,
    provider VARCHAR(30) NOT NULL DEFAULT 'MPESA',
    status VARCHAR(30) NOT NULL DEFAULT 'INITIATED',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP
);

-- Indexes for payment_intents
CREATE INDEX IF NOT EXISTS idx_intents_checkout_request ON payment_intents(checkout_request_id);
CREATE INDEX IF NOT EXISTS idx_intents_order ON payment_intents(service_order_id);

-- Create payment_gateway_events table
CREATE TABLE IF NOT EXISTS payment_gateway_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    provider VARCHAR(30) NOT NULL DEFAULT 'MPESA',
    merchant_request_id VARCHAR(100),
    checkout_request_id VARCHAR(100),
    result_code INTEGER,
    result_description TEXT,
    receipt_number VARCHAR(100),
    amount NUMERIC(19,2),
    phone_number VARCHAR(30),
    transaction_date TIMESTAMP,
    raw_payload TEXT NOT NULL,
    received_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Indexes for payment_gateway_events
CREATE INDEX IF NOT EXISTS idx_gateway_events_checkout ON payment_gateway_events(checkout_request_id);
CREATE INDEX IF NOT EXISTS idx_gateway_events_receipt ON payment_gateway_events(receipt_number);
