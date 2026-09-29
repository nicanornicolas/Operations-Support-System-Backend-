ALTER TABLE service_orders
    ADD COLUMN IF NOT EXISTS pppoe_package_id UUID REFERENCES pppoe_packages(id);

ALTER TABLE account_postings
    ADD COLUMN IF NOT EXISTS pppoe_package_id UUID REFERENCES pppoe_packages(id);
