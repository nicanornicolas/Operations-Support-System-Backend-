-- Monthly analytics targets: the goal a company sets for a month, for all its routers or
-- for one router. Two goals exist: REVENUE_COLLECTED (money) and NEW_SUBSCRIBERS (a count).
--
-- A target is configuration. It never changes revenue or subscriber records; progress
-- against it is read from those records each time the analytics page is opened.
--
-- router_id is network_device.id (the id payments and ledger postings carry); NULL = every
-- router. One target per company, goal, month and router.
-- Additive and idempotent.

CREATE TABLE IF NOT EXISTS analytics_targets (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     uuid NOT NULL REFERENCES companies(id),
    company_id    varchar(50) NOT NULL,
    metric        varchar(30) NOT NULL CHECK (metric IN ('REVENUE_COLLECTED', 'NEW_SUBSCRIBERS')),
    -- first day of the month the target is for
    target_month  date NOT NULL CHECK (EXTRACT(DAY FROM target_month) = 1),
    router_id     bigint REFERENCES network_device(id) ON DELETE CASCADE,
    target_value  numeric(14,2) NOT NULL CHECK (target_value >= 0),
    created_by    varchar(100),
    updated_by    varchar(100),
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_analytics_targets_scope
    ON analytics_targets (tenant_id, metric, target_month, (COALESCE(router_id, 0)));

DROP TRIGGER IF EXISTS trg_stamp_tenant ON analytics_targets;
CREATE TRIGGER trg_stamp_tenant BEFORE INSERT ON analytics_targets
    FOR EACH ROW EXECUTE FUNCTION app.stamp_tenant();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON analytics_targets TO ibs_app;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
        GRANT SELECT ON analytics_targets TO ibs_readonly_platform;
    END IF;
END $$;

CALL app.secure_tenant_table('analytics_targets');
