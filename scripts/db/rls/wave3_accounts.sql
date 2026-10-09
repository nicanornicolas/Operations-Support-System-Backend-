-- Row security wave 3, part 1: user accounts. NOT a Flyway migration yet (rehearsal copy only).
-- Accounts with a company behave like any company table. Accounts with no company (an
-- investor's login, a retired account) are read and written in platform scope only. An
-- investor reads their own account.
CALL app.secure_optional_tenant_table('users');
CALL app.allow_investor_read('users', 'investor_id');
