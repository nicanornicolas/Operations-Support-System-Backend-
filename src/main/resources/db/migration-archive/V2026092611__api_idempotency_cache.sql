-- api_idempotency_cache: claim-first idempotency store (IdempotencyCacheService).
-- The table was previously created by hand with no migration; this makes it
-- reproducible and adds body binding. Idempotent on both fresh and hand-built DBs.
--
-- Scope: (idempotency_key, principal_name, endpoint) is unique.
-- body_hash:        SHA-256 of the canonical request body; a reused key with a
--                   different body is rejected (422 IDEMPOTENCY_KEY_REUSED).
-- response_status/
-- response_body:    NULL while the first request is in progress (the claim), then the
--                   response every same-key, same-body retry replays.
-- created_at:       retention clock; rows older than idempotency.retention-hours
--                   (default 24) are purged hourly.

CREATE TABLE IF NOT EXISTS api_idempotency_cache (
    cache_id        bigserial PRIMARY KEY,
    idempotency_key varchar(120) NOT NULL,
    principal_name  varchar(160) NOT NULL,
    endpoint        varchar(220) NOT NULL,
    request_hash    varchar(128) NOT NULL,
    body_hash       varchar(64),
    response_status integer,
    response_body   text,
    created_at      timestamp without time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE api_idempotency_cache ADD COLUMN IF NOT EXISTS body_hash varchar(64);
ALTER TABLE api_idempotency_cache ADD COLUMN IF NOT EXISTS created_at timestamp without time zone NOT NULL DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE api_idempotency_cache ALTER COLUMN response_status DROP NOT NULL;
ALTER TABLE api_idempotency_cache ALTER COLUMN response_body DROP NOT NULL;

-- ON CONFLICT (idempotency_key, principal_name, endpoint) needs a unique index on
-- exactly these columns. Hand-built tables may already carry one under an
-- auto-generated name; only add ours when none exists.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_index i
        JOIN pg_class t ON t.oid = i.indrelid
        WHERE t.relname = 'api_idempotency_cache'
          AND i.indisunique
          AND i.indpred IS NULL
          AND (
              SELECT array_agg(a.attname::text ORDER BY a.attname::text)
              FROM unnest(i.indkey::int2[]) AS k(attnum)
              JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = k.attnum
          ) = ARRAY['endpoint', 'idempotency_key', 'principal_name']
    ) THEN
        CREATE UNIQUE INDEX uq_api_idempotency_cache_scope
            ON api_idempotency_cache (idempotency_key, principal_name, endpoint);
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_api_idempotency_cache_created_at
    ON api_idempotency_cache (created_at);
