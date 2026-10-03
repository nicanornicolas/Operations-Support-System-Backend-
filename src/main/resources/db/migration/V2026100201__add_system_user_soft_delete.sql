ALTER TABLE users ADD COLUMN IF NOT EXISTS deleted_at timestamp without time zone;
CREATE INDEX IF NOT EXISTS idx_users_not_deleted ON users (idxno) WHERE deleted_at IS NULL;
