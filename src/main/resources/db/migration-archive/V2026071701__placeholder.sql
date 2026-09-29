-- V2026071701: Create customer_devices table
CREATE SEQUENCE IF NOT EXISTS customer_devices_idxno_seq;

CREATE TABLE IF NOT EXISTS customer_devices (
    idxno BIGINT NOT NULL DEFAULT nextval('customer_devices_idxno_seq'),
    customer_idxno BIGINT NOT NULL,
    mac_address VARCHAR(17) NOT NULL,
    device_name VARCHAR(100) NOT NULL,
    status VARCHAR(50) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_customer_devices PRIMARY KEY (idxno),
    CONSTRAINT fk_customer_devices_customer FOREIGN KEY (customer_idxno) REFERENCES customers(idxno),
    CONSTRAINT uq_customer_devices_mac_address UNIQUE (mac_address),
    CONSTRAINT ck_customer_devices_status CHECK (status IN ('ACTIVE', 'DISABLED'))
);

ALTER SEQUENCE customer_devices_idxno_seq OWNED BY customer_devices.idxno;

CREATE INDEX IF NOT EXISTS idx_customer_devices_customer_idxno ON customer_devices (customer_idxno);
CREATE INDEX IF NOT EXISTS idx_customer_devices_status ON customer_devices (status);
