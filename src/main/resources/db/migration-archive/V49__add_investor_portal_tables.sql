-- =============================================================================
-- Migration: V49__add_investor_portal_tables.sql
-- Description: Creates investor portal session table for separate portal authentication
-- =============================================================================

CREATE TABLE IF NOT EXISTS investor_portal_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    investor_id BIGINT NOT NULL,
    token VARCHAR(512) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL,
    CONSTRAINT fk_investor_portal_sessions_investor FOREIGN KEY (investor_id) REFERENCES users(idxno)
);

CREATE INDEX IF NOT EXISTS idx_investor_portal_sessions_investor_id ON investor_portal_sessions(investor_id);
CREATE INDEX IF NOT EXISTS idx_investor_portal_sessions_token ON investor_portal_sessions(token);
