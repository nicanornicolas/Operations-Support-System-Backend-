CREATE TABLE IF NOT EXISTS orphaned_mpesa_callbacks (
    id BIGSERIAL PRIMARY KEY,
    checkout_request_id VARCHAR(100) NOT NULL UNIQUE,
    result_code INTEGER,
    result_desc VARCHAR(500),
    received_at TIMESTAMP NOT NULL
);
