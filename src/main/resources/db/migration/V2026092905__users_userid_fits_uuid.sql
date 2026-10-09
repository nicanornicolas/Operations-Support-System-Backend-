-- users.userid holds a UUID for PPPoE customers: CustomerService (router customers) and the CSV
-- client import write UUID.randomUUID().toString(), and invoices, manual payments and tickets read it
-- back with UUID.fromString(). At varchar(20) every such insert failed with
-- "value too long for type character varying(20)". 36 = canonical UUID text length.
-- Widening a varchar is a catalog-only change in PostgreSQL: no table rewrite, no data change.
-- First committed as V2026100703; renamed to run after V2026100704..V2026100803, which databases
-- had already applied (out-of-order=false refuses a lower pending version). Never applied as 2026100703.
ALTER TABLE users ALTER COLUMN userid TYPE varchar(36);
