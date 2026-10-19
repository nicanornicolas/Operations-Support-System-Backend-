-- People allowed to open the API documentation (Swagger UI), and an audit trail of every sign-in,
-- failed attempt, lock-out, sign-out and idle timeout on that page. Platform-level: no tenant_id.

CREATE TABLE IF NOT EXISTS api_docs_users (
    id               BIGSERIAL    PRIMARY KEY,
    username         VARCHAR(100) NOT NULL,
    password_hash    VARCHAR(100) NOT NULL,          -- BCrypt ($2a$/$2b$)
    full_name        VARCHAR(150),
    email            VARCHAR(255),
    active           BOOLEAN      NOT NULL DEFAULT TRUE,
    failed_attempts  INTEGER      NOT NULL DEFAULT 0,
    locked_until     TIMESTAMPTZ,
    last_login_at    TIMESTAMPTZ,
    created_by       VARCHAR(100),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_api_docs_users_username ON api_docs_users (lower(username));

CREATE TABLE IF NOT EXISTS api_docs_audit (
    id          BIGSERIAL    PRIMARY KEY,
    username    VARCHAR(100),
    event       VARCHAR(30)  NOT NULL,   -- LOGIN_SUCCESS LOGIN_FAILED LOGIN_LOCKED LOGOUT SESSION_TIMEOUT SESSION_EXPIRED USER_CREATED
    ip_address  VARCHAR(64),
    user_agent  VARCHAR(500),
    details     VARCHAR(500),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_api_docs_audit_created ON api_docs_audit (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_api_docs_audit_user ON api_docs_audit (lower(username), created_at DESC);

-- The application connects as ibs_app where that role exists (R0 roles).
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE ON api_docs_users TO ibs_app;
        GRANT SELECT, INSERT ON api_docs_audit TO ibs_app;
        GRANT USAGE, SELECT ON SEQUENCE api_docs_users_id_seq, api_docs_audit_id_seq TO ibs_app;
    END IF;
END $$;
