-- =============================================================================
-- An investor's name is unique among investors only (2026-10-30).
-- Additive and safe to run more than once.
--
-- Every company has a register record of its own (kind COMPANY, V2026101302) named after
-- the company. The unique name rule covered those too, so "Beesmart F" could not be
-- registered as an investor because company Beesmart F already held the name, and a new
-- company named like an existing investor could not get its standing agreement.
-- The rule now covers real investors (kind INVESTOR) only. COMPANY records stay one per
-- company through uq_investors_own_company.
-- =============================================================================

DROP INDEX IF EXISTS uq_investors_legal_name;

CREATE UNIQUE INDEX IF NOT EXISTS uq_investors_legal_name_investor
    ON investors (lower(legal_name)) WHERE kind = 'INVESTOR';
