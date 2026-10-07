-- users.userid holds a UUID for PPPoE customers: CustomerService (router customers) and the CSV
-- client import write UUID.randomUUID().toString(), and invoices, manual payments and tickets read it
-- back with UUID.fromString(). At varchar(20) every such insert failed with
-- "value too long for type character varying(20)". 36 = canonical UUID text length.
-- Widening a varchar is a catalog-only change in PostgreSQL: no table rewrite, no data change.
ALTER TABLE users ALTER COLUMN userid TYPE varchar(36);
