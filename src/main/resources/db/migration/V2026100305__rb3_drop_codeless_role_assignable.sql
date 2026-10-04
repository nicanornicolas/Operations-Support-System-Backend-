-- =============================================================================
-- RB-3 (OQ-T) — drop code-less role_assignable rows.
--
-- CUSTOMER_SERVICE and FINANCE_OFFICER are role_key-only identities: they have no
-- stored compatibility code, and the `app.sync_user_role_key` trigger raises
-- check_violation when a role_key with no stored code is written to users. Until a
-- later migration expands the CHECK vocabulary, assigning CUSTOMER_SERVICE would
-- fail at write time, so its delegation rows are removed now. FINANCE_OFFICER is not
-- in the seed below and collapses onto FINANCE_MANAGER (03) at the identity layer
-- (RoleCodes/RoleKeys).
--
-- Additive and idempotent (DELETE ... WHERE). Never edit V2026100302; this appends
-- the RB-3 cleanup.
-- =============================================================================

DELETE FROM role_assignable WHERE assignable_role_key = 'CUSTOMER_SERVICE';
