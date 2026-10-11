-- =============================================================================
-- A package can be offered on every router of its company, or only on chosen ones.
--
-- Before: a package belonged to a company and was shown and sold on every MikroTik of that
-- company. A company with routers at different sites (e.g. Westlands and Brazil) could not
-- offer a different price list per site.
-- After:
--   net_packages.router_scope   ALL       offered on every router of the company, including
--                                         routers added later (the default: nothing changes
--                                         for existing packages)
--                               SELECTED  offered only on the routers listed in
--                                         net_package_routers
--   net_package_routers         one row per (package, router) where a SELECTED package is offered
--
-- The company-aware keys make a package/router pair of two different companies impossible.
-- Deleting a package or a router removes its rows here.
-- Additive and idempotent.
-- =============================================================================

ALTER TABLE net_packages
    ADD COLUMN IF NOT EXISTS router_scope varchar(10) NOT NULL DEFAULT 'ALL';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_net_packages_router_scope') THEN
        ALTER TABLE net_packages ADD CONSTRAINT chk_net_packages_router_scope
            CHECK (router_scope IN ('ALL', 'SELECTED'));
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS net_package_routers (
    tenant_id  uuid   NOT NULL REFERENCES companies(id),
    package_id bigint NOT NULL,
    router_id  bigint NOT NULL,
    created_by varchar(100),
    created_at timestamp NOT NULL DEFAULT now(),
    PRIMARY KEY (package_id, router_id),
    CONSTRAINT fk_net_package_routers_package_tenant
        FOREIGN KEY (tenant_id, package_id) REFERENCES net_packages (tenant_id, idxno) ON DELETE CASCADE,
    CONSTRAINT fk_net_package_routers_router_tenant
        FOREIGN KEY (tenant_id, router_id) REFERENCES network_device (tenant_id, id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_net_package_routers_router ON net_package_routers (router_id);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON net_package_routers TO ibs_app;
    END IF;
END $$;

-- same row security as net_packages: a company sees and changes only its own rows
CALL app.secure_tenant_table('net_package_routers');
