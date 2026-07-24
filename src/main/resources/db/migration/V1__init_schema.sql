-- ============================================================
-- IBS - Internet Billing System
-- V1 Initial Schema Migration
-- ============================================================

-- 1. Users
CREATE TABLE users (
    idxno           BIGSERIAL PRIMARY KEY,
    username        VARCHAR(50) UNIQUE NOT NULL,
    userid          VARCHAR(20) NOT NULL,
    password        TEXT NOT NULL,
    role            VARCHAR(20) NOT NULL,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    isactive        BOOLEAN DEFAULT TRUE,
    fname           VARCHAR(50) NOT NULL,
    middle_name     VARCHAR(50),
    other_name      VARCHAR(50),
    full_name       VARCHAR(200) GENERATED ALWAYS AS
        (TRIM(fname || ' ' || COALESCE(middle_name || ' ', '') || COALESCE(other_name, ''))) STORED,
    email           VARCHAR(100) UNIQUE,
    phone_number    VARCHAR(20) UNIQUE
);

-- 2. Customers
CREATE TABLE customers (
    idxno           BIGSERIAL PRIMARY KEY,
    username        VARCHAR(50) UNIQUE NOT NULL,
    password        TEXT NOT NULL,
    firstname       VARCHAR(50) NOT NULL,
    lname           VARCHAR(50) NOT NULL,
    full_name       VARCHAR(150) GENERATED ALWAYS AS
        (TRIM(firstname || ' ' || lname)) STORED,
    email           VARCHAR(100) UNIQUE,
    phone_number    VARCHAR(20) UNIQUE,
    is_active       BOOLEAN DEFAULT TRUE,
    datecreated     TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    acno            VARCHAR(100),
    accesspoint     VARCHAR(50),
    ip              TEXT NOT NULL,
    package         TEXT NOT NULL,
    custtype        VARCHAR(50) NOT NULL,
    issub_active    BOOLEAN DEFAULT TRUE,
    can_login       BOOLEAN DEFAULT TRUE,
    role            VARCHAR(20) NOT NULL,
    lastactivedate  TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 3. Sessions
CREATE TABLE sessions (
    idxno                   BIGSERIAL PRIMARY KEY,
    username                VARCHAR(50) NOT NULL,
    acno                    VARCHAR(100),
    ip_address              INET,
    payment_ref             VARCHAR(100),
    payment_mode            VARCHAR(50),
    mac_address             VARCHAR(50),
    router                  VARCHAR(100),
    mikrotik                VARCHAR(100),
    session_start           TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    session_timer           INTERVAL,
    session_status          BOOLEAN DEFAULT TRUE,
    session_end             TIMESTAMP,
    last_online             TIMESTAMP,
    package                 VARCHAR(100),
    subscription_category   VARCHAR(50),
    lost_time               VARCHAR(100),
    device_type             VARCHAR(50)
);

-- 4. Mikrotik Routers
CREATE TABLE mikrotik_routers (
    idxno               BIGSERIAL PRIMARY KEY,
    name                VARCHAR(100) NOT NULL,
    ip_address          INET NOT NULL,
    mac_address         VARCHAR(50),
    api_port            INTEGER DEFAULT 8728,
    api_username        VARCHAR(50),
    api_password        TEXT,
    location            VARCHAR(100),
    online_status       BOOLEAN DEFAULT FALSE,
    last_online         TIMESTAMP,
    cpu_usage           NUMERIC(5,2),
    memory_usage        NUMERIC(5,2),
    routeros_version    VARCHAR(50),
    board_name          VARCHAR(100),
    capacity            INTEGER,
    current_sessions    INTEGER DEFAULT 0,
    is_connected        BOOLEAN DEFAULT FALSE,
    date_added          TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 5. Access Services (PPPoE, Hotspot)
CREATE TABLE access_services (
    idxno           BIGSERIAL PRIMARY KEY,
    service_name    VARCHAR(50),
    service_type    VARCHAR(20),
    router_id       BIGINT,
    interface_name  VARCHAR(50),
    ip_pool         VARCHAR(50),
    profile_name    VARCHAR(50),
    status          BOOLEAN DEFAULT TRUE,
    FOREIGN KEY (router_id) REFERENCES mikrotik_routers(idxno)
);

-- 6. Network Routers
CREATE TABLE network_routers (
    idxno               BIGSERIAL PRIMARY KEY,
    name                VARCHAR(100) NOT NULL,
    ip_address          INET NOT NULL,
    mac_address         VARCHAR(50),
    router_type         VARCHAR(50),
    location            VARCHAR(100),
    status              BOOLEAN DEFAULT FALSE,
    last_online         TIMESTAMP,
    uptime              INTERVAL,
    firmware_version    VARCHAR(50),
    model               VARCHAR(100),
    serial_number       VARCHAR(100),
    capacity            INTEGER,
    current_load        INTEGER DEFAULT 0,
    parent_mikrotik_id  BIGINT,
    connection_type     VARCHAR(50),
    interface_uplink    VARCHAR(50),
    latitude            NUMERIC(10,6),
    longitude           NUMERIC(10,6),
    installation_date   TIMESTAMP,
    last_maintenance    TIMESTAMP,
    notes               TEXT,
    date_added          TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (parent_mikrotik_id) REFERENCES mikrotik_routers(idxno)
);

-- 7. Internet Packages
CREATE TABLE internet_packages (
    idxno               BIGSERIAL PRIMARY KEY,
    package_name        VARCHAR(100) NOT NULL,
    speed_download      INTEGER,
    speed_upload        INTEGER,
    price               NUMERIC(10,2),
    validity_days       INTEGER,
    service_type        VARCHAR(20),
    device_type         VARCHAR(50),
    mikrotik_profile    VARCHAR(50),
    enable_burst        BOOLEAN DEFAULT FALSE,
    rate_limit          VARCHAR(50),
    burst_limit         VARCHAR(50),
    burst_threshold     VARCHAR(50),
    burst_time          VARCHAR(50),
    priority            INTEGER DEFAULT 8,
    date_created        TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 8. Customer Subscriptions
CREATE TABLE customer_subscriptions (
    idxno       BIGSERIAL PRIMARY KEY,
    customer_id BIGINT,
    router_id   BIGINT,
    service_id  BIGINT,
    package_id  BIGINT,
    username    VARCHAR(50),
    password    TEXT,
    start_date  TIMESTAMP,
    expiry_date TIMESTAMP,
    status      VARCHAR(20),
    FOREIGN KEY (customer_id) REFERENCES customers(idxno),
    FOREIGN KEY (router_id) REFERENCES mikrotik_routers(idxno),
    FOREIGN KEY (service_id) REFERENCES access_services(idxno),
    FOREIGN KEY (package_id) REFERENCES internet_packages(idxno)
);

-- 9. Network Devices
CREATE TABLE network_devices (
    idxno               BIGSERIAL PRIMARY KEY,
    device_name         VARCHAR(100) NOT NULL,
    device_type         VARCHAR(50),
    ip_address          INET,
    mac_address         VARCHAR(50),
    model               VARCHAR(100),
    vendor              VARCHAR(100),
    serial_number       VARCHAR(100),
    location            VARCHAR(150),
    status              BOOLEAN DEFAULT FALSE,
    last_online         TIMESTAMP,
    firmware_version    VARCHAR(50),
    capacity            INTEGER,
    current_load        INTEGER DEFAULT 0,
    connection_type     VARCHAR(50),
    uplink_device_type  VARCHAR(50),
    uplink_device_id    BIGINT,
    monitoring_enabled  BOOLEAN DEFAULT TRUE,
    latitude            NUMERIC(10,6),
    longitude           NUMERIC(10,6),
    installation_date   TIMESTAMP,
    last_maintenance    TIMESTAMP,
    notes               TEXT,
    date_added          TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 10. Device Ports
CREATE TABLE device_ports (
    idxno               BIGSERIAL PRIMARY KEY,
    device_id           BIGINT NOT NULL,
    port_name           VARCHAR(50) NOT NULL,
    port_type           VARCHAR(50),
    port_number         INTEGER,
    vlan_id             INTEGER,
    max_capacity        INTEGER,
    current_usage       INTEGER DEFAULT 0,
    port_status         BOOLEAN DEFAULT TRUE,
    speed               VARCHAR(50),
    description         TEXT,
    connected_device_id BIGINT,
    date_added          TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (device_id) REFERENCES network_devices(idxno)
);

-- 11. Mikrotik Command Templates
CREATE TABLE mikrotik_command_templates (
    idxno           BIGSERIAL PRIMARY KEY,
    command_name    VARCHAR(100),
    service_type    VARCHAR(20),
    command_script  TEXT,
    requires_profile BOOLEAN DEFAULT FALSE,
    requires_queue  BOOLEAN DEFAULT FALSE,
    is_active       BOOLEAN DEFAULT TRUE,
    date_added      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 12. Roles
CREATE TABLE roles (
    idxno       BIGSERIAL PRIMARY KEY,
    name        VARCHAR(50) UNIQUE NOT NULL,
    description TEXT,
    created_at  TIMESTAMPTZ DEFAULT NOW()
);

-- 13. Menu Items
CREATE TABLE menu_items (
    idxno       BIGSERIAL PRIMARY KEY,
    parent_id   BIGINT REFERENCES menu_items(idxno) ON DELETE CASCADE,
    label       VARCHAR(100) NOT NULL,
    route       VARCHAR(255),
    icon        VARCHAR(100),
    sort_order  INT DEFAULT 0,
    is_active   BOOLEAN DEFAULT TRUE,
    created_at  TIMESTAMPTZ DEFAULT NOW()
);

-- 14. Role Menu Permissions
CREATE TABLE role_menu_permissions (
    idxno           BIGSERIAL,
    role_id         BIGINT REFERENCES roles(idxno) ON DELETE CASCADE,
    menu_item_id    BIGINT REFERENCES menu_items(idxno) ON DELETE CASCADE,
    can_view        BOOLEAN DEFAULT TRUE,
    can_create      BOOLEAN DEFAULT FALSE,
    can_edit        BOOLEAN DEFAULT FALSE,
    can_delete      BOOLEAN DEFAULT FALSE,
    PRIMARY KEY (role_id, menu_item_id)
);

-- 15. System Parameters
CREATE TABLE sys_parameters (
    idxno       BIGSERIAL PRIMARY KEY,
    param_code  VARCHAR(20)  NOT NULL,
    param_name  VARCHAR(100) NOT NULL,
    param_cat   VARCHAR(50)  NOT NULL,
    param_assoc VARCHAR(50),
    item_code   VARCHAR(20),
    visible     SMALLINT DEFAULT 1,
    sort_order  INT DEFAULT 0,
    created_at  TIMESTAMPTZ DEFAULT NOW(),
    updated_at  TIMESTAMPTZ DEFAULT NOW(),
    CONSTRAINT uq_param_cat_code UNIQUE (param_cat, param_code)
);

-- 16. Payments
CREATE TABLE payments (
    idxno               BIGSERIAL PRIMARY KEY,
    user_id             BIGINT NOT NULL,
    username            VARCHAR(100) NOT NULL,
    account_number      VARCHAR(50) NOT NULL,
    receipt_number      VARCHAR(100) UNIQUE NOT NULL,
    external_reference  VARCHAR(100),
    amount              NUMERIC(12,2) NOT NULL,
    currency            VARCHAR(10) DEFAULT 'KES',
    payment_mode        VARCHAR(30) NOT NULL,
    phone_number        VARCHAR(20),
    package_id          BIGINT,
    package_name        VARCHAR(100),
    package_price       NUMERIC(12,2),
    is_checked          BOOLEAN DEFAULT FALSE,
    is_disbursed        BOOLEAN DEFAULT FALSE,
    status              VARCHAR(30) DEFAULT 'PENDING',
    paid_at             TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    checked_at          TIMESTAMP,
    disbursed_at        TIMESTAMP,
    created_at          TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    created_by          VARCHAR(50),
    checked_by          VARCHAR(50),
    raw_payload         JSONB
);

-- 17. Vouchers
CREATE TABLE vouchers (
    idxno               BIGSERIAL PRIMARY KEY,
    voucher_code        VARCHAR(50) UNIQUE NOT NULL,
    package_id          BIGINT NOT NULL,
    amount              NUMERIC(12,2),
    validity_days       INTEGER,
    number_of_voucher   INTEGER,
    is_used             BOOLEAN DEFAULT FALSE,
    send_sms            BOOLEAN DEFAULT FALSE,
    used_by_user_id     BIGINT,
    used_by_username    VARCHAR(100),
    used_at             TIMESTAMP,
    expires_at          TIMESTAMP,
    status              VARCHAR(30) DEFAULT 'ACTIVE',
    generated_at        TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    generated_by        VARCHAR(50),
    batch_no            VARCHAR(50),
    created_at          TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 18. Invoices
CREATE TABLE invoices (
    idxno                   BIGSERIAL PRIMARY KEY,
    user_id                 BIGINT NOT NULL,
    username                VARCHAR(100),
    account_number          VARCHAR(50),
    invoice_number          VARCHAR(50) UNIQUE NOT NULL,
    package_id              BIGINT,
    package_name            VARCHAR(100),
    billing_period_start    DATE,
    billing_period_end      DATE,
    amount                  NUMERIC(12,2) NOT NULL,
    tax_amount              NUMERIC(12,2) DEFAULT 0,
    discount_amount         NUMERIC(12,2) DEFAULT 0,
    total_amount            NUMERIC(12,2) NOT NULL,
    paid_amount             NUMERIC(12,2) DEFAULT 0,
    remaining_amount        NUMERIC(12,2) NOT NULL,
    status                  VARCHAR(30) DEFAULT 'PENDING',
    issue_date              DATE DEFAULT CURRENT_DATE,
    due_date                DATE NOT NULL,
    paid_at                 TIMESTAMP,
    penalty_amount          NUMERIC(12,2) DEFAULT 0,
    created_at              TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at              TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    created_by              VARCHAR(50),
    notes                   TEXT
);

-- 19. Expenses
CREATE TABLE expenses (
    idxno               BIGSERIAL PRIMARY KEY,
    expense_type        VARCHAR(50) NOT NULL,
    category            VARCHAR(50),
    amount              NUMERIC(12,2) NOT NULL,
    currency            VARCHAR(10) DEFAULT 'KES',
    tax_amount          NUMERIC(12,2) DEFAULT 0,
    payment_method      VARCHAR(30) NOT NULL,
    reference_number    VARCHAR(100),
    vendor_name         VARCHAR(150),
    vendor_contact      VARCHAR(50),
    expense_date        DATE NOT NULL,
    recorded_at         TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    receipt_url         TEXT,
    receipt_file_name   VARCHAR(255),
    status              VARCHAR(30) DEFAULT 'PENDING',
    approved_by         VARCHAR(50),
    approved_at         TIMESTAMP,
    description         TEXT,
    created_by          VARCHAR(50),
    created_at          TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 20. Ledger Entries (GL)
CREATE TABLE ledger_entries (
    idxno           BIGSERIAL PRIMARY KEY,
    account_id      BIGINT NOT NULL,
    reference_id    BIGINT,
    reference_table VARCHAR(50),
    debit_amount    NUMERIC(12,2) DEFAULT 0,
    credit_amount   NUMERIC(12,2) DEFAULT 0,
    entry_date      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 21. Accounts (Chart of Accounts)
CREATE TABLE accounts (
    idxno           BIGSERIAL PRIMARY KEY,
    account_code    VARCHAR(20) UNIQUE NOT NULL,
    account_name    VARCHAR(100) NOT NULL,
    account_type    VARCHAR(30) NOT NULL,
    is_system       BOOLEAN DEFAULT TRUE,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 22. Notification Providers
CREATE TABLE notification_providers (
    idxno           BIGSERIAL PRIMARY KEY,
    channel         VARCHAR(20) NOT NULL,
    provider_name   VARCHAR(100) NOT NULL,
    api_url         TEXT,
    api_key         TEXT,
    api_secret      TEXT,
    sender_id       VARCHAR(100),
    from_email      VARCHAR(150),
    from_name       VARCHAR(100),
    is_active       BOOLEAN DEFAULT TRUE,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 23. Notification Templates
CREATE TABLE notification_templates (
    idxno           BIGSERIAL PRIMARY KEY,
    channel         VARCHAR(20) NOT NULL,
    template_code   VARCHAR(50) UNIQUE NOT NULL,
    template_name   VARCHAR(100),
    subject         VARCHAR(255),
    body            TEXT NOT NULL,
    is_active       BOOLEAN DEFAULT TRUE,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 24. Notification Logs
CREATE TABLE notification_logs (
    idxno               BIGSERIAL PRIMARY KEY,
    channel             VARCHAR(20) NOT NULL,
    recipient           VARCHAR(150) NOT NULL,
    template_code       VARCHAR(50),
    message_body        TEXT,
    status              VARCHAR(30) DEFAULT 'PENDING',
    provider_response   TEXT,
    sent_at             TIMESTAMP,
    created_at          TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 25. Notification Campaigns
CREATE TABLE notification_campaigns (
    idxno           BIGSERIAL PRIMARY KEY,
    channel         VARCHAR(20) NOT NULL,
    campaign_name   VARCHAR(150),
    template_code   VARCHAR(50),
    custom_message  TEXT,
    target_group    VARCHAR(100),
    status          VARCHAR(30) DEFAULT 'PENDING',
    scheduled_at    TIMESTAMP,
    created_by      VARCHAR(50),
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 26. User Notifications (In-system)
CREATE TABLE user_notifications (
    idxno               BIGSERIAL PRIMARY KEY,
    user_id             BIGINT NOT NULL,
    title               VARCHAR(150) NOT NULL,
    message             TEXT NOT NULL,
    notification_type   VARCHAR(50),
    is_read             BOOLEAN DEFAULT FALSE,
    reference_id        BIGINT,
    reference_table     VARCHAR(50),
    created_at          TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- ============================================================
-- Indexes for performance
-- ============================================================
CREATE INDEX idx_payments_username ON payments(username);
CREATE INDEX idx_payments_account ON payments(account_number);
CREATE INDEX idx_payments_paid_at ON payments(paid_at);
CREATE INDEX idx_payments_status ON payments(status);
CREATE INDEX idx_payments_phone ON payments(phone_number);
CREATE INDEX idx_sessions_username ON sessions(username);
CREATE INDEX idx_customers_username ON customers(username);
CREATE INDEX idx_sysparams_cat ON sys_parameters(param_cat);
CREATE INDEX idx_sysparams_visible ON sys_parameters(param_cat, visible);