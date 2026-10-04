-- R-01: guarantee a unique companies.code even on databases where the
-- original V25 inline UNIQUE constraint was applied case-insensitively or
-- where a platform alike index is missing.
CREATE UNIQUE INDEX IF NOT EXISTS uq_companies_code ON companies(code);