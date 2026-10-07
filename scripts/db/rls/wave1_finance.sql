-- Row security wave 1: finance. NOT a Flyway migration yet: it becomes
-- src/main/resources/db/migration/V<date>__row_security_wave1_finance.sql when the wave is
-- released (see docs/multitenancy/remaining-work.md, step 4). Until then it is run by hand
-- on the rehearsal copy only.
--
-- Way back for one table:  CALL app.unsecure_tenant_table('account_postings');

CALL app.secure_tenant_table('account_postings');
CALL app.allow_investor_read('account_postings', 'investor_id');   -- an investor reads entries credited to them
CALL app.secure_tenant_table('expenses');
CALL app.secure_tenant_table('invoices');
CALL app.secure_tenant_table('statements');
CALL app.secure_tenant_table('refunds');
CALL app.secure_tenant_table('write_offs');
CALL app.secure_tenant_table('service_credits');
