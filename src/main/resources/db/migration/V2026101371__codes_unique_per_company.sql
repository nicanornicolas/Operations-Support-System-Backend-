-- Step 7 (stage 7.5, first part): codes a company chooses or is issued are unique inside
-- that company, not across the platform (owner's choice 6, 2026-10-05).
--
-- Changed here:
--   asset_item.asset_tag     a company's own tag ("RTR-001"). Two companies could not use
--                            the same tag, and the refusal told one company that another
--                            holds it.
--   expenses.expense_number  EXP-<year>-<six random digits>. Every company drew from the
--                            same 900,000 numbers a year, and a collision with another
--                            company's expense failed the save.
--
-- Deliberately NOT changed (each stays unique across the platform):
--   usernames, e-mail addresses, phone numbers             choice 6
--   serial numbers, MAC addresses, tunnel and router addresses, keys   physical or network facts
--   M-Pesa receipts and checkout ids                       issued by Safaricom
--   invoice and voucher-batch numbers                      already carry the company code
--   ticket numbers                                         one platform-wide sequence
--   the chart of accounts, regions, roles, companies, investors   shared platform registers
--   voucher codes and RADIUS login entries                 a voucher code is the RADIUS username;
--                            they follow once FreeRADIUS matches entries by company (7.2)
--
-- Both tables are under row security and their company column is mandatory, so the new keys
-- cannot hold a row without a company.
ALTER TABLE asset_item DROP CONSTRAINT IF EXISTS asset_item_asset_tag_key;
DROP INDEX IF EXISTS uq_asset_item_asset_tag_ci;
CREATE UNIQUE INDEX IF NOT EXISTS uq_asset_item_tenant_asset_tag_ci
    ON asset_item (tenant_id, lower(btrim(asset_tag::text)));

ALTER TABLE expenses DROP CONSTRAINT IF EXISTS expenses_expense_number_key;
CREATE UNIQUE INDEX IF NOT EXISTS uq_expenses_tenant_expense_number
    ON expenses (tenant_id, expense_number);
