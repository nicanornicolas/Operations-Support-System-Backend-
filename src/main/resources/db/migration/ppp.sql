

CREATE SEQUENCE IF NOT EXISTS net_packages_idxno_seq;
CREATE SEQUENCE IF NOT EXISTS net_packages_idxno_seq;
CREATE TABLE IF NOT EXISTS net_packages (
    idxno BIGINT NOT NULL DEFAULT nextval('net_packages_idxno_seq'),
    package_name VARCHAR(150) NOT NULL,
    price NUMERIC(10,2) NOT NULL,
    package_category VARCHAR(50),--(Hourly, Daily, Weekly,Monthly,Special Offers, Unlimited)
    validity_type VARCHAR(20),--(Min,hours,days,weeks, months)
    validity_value INTEGER, --e.g 1,2,3
	bandwidth_type VARCHAR (50), --EG, kbps/mbps,gbps
    active_status BOOLEAN DEFAULT TRUE,
    speed_download INTEGER,
    speed_upload INTEGER,
    enable_burst BOOLEAN DEFAULT FALSE,
    rate_limit VARCHAR(50),
    burst_limit VARCHAR(50),
    burst_threshold VARCHAR(50),
    burst_time VARCHAR(50),
    date_created TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100),
    approved_by VARCHAR(100),
    is_approved BOOLEAN DEFAULT FALSE,
    PRIMARY KEY (idxno)
);



