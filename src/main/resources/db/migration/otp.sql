CREATE TABLE IF NOT EXISTS otp_tokens (
    id          BIGINT          NOT NULL AUTO_INCREMENT,
    email       VARCHAR(255)    NOT NULL,
    otp         VARCHAR(10)     NOT NULL,
    expires_at  DATETIME        NOT NULL,
    used        BOOLEAN         NOT NULL DEFAULT FALSE,
    created_at  DATETIME        NOT NULL,

    PRIMARY KEY (id),
    INDEX idx_otp_email (email)
);