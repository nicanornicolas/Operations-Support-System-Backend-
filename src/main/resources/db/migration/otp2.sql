CREATE TABLE IF NOT EXISTS otp_tokens (
    id          BIGSERIAL       PRIMARY KEY,
    email       VARCHAR(255)    NOT NULL,
    otp         VARCHAR(10)     NOT NULL,
    expires_at  TIMESTAMP       NOT NULL,
    used        BOOLEAN         NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMP       NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_otp_email ON otp_tokens (email);