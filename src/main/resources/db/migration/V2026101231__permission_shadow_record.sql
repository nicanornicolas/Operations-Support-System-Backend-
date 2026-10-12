-- Permissions, shadow mode: what the permission catalogue would allow or refuse, kept.
--
-- In SHADOW the application lets every request through and only notes what the catalogue
-- would have decided. Those notes went to the application log, which is emptied by every
-- deploy, so the one-billing-cycle observation did not survive. The application now adds
-- them up in memory and writes the totals here once a minute: one row per role, permission,
-- action, decision and endpoint pattern. Nothing here refuses anything.
CREATE TABLE IF NOT EXISTS app.permission_shadow (
    role_code   text        NOT NULL,
    menu        text        NOT NULL,   -- menu_items.permission_key the endpoint asks for
    action      text        NOT NULL,   -- VIEW, CREATE, EDIT, DELETE
    decision    text        NOT NULL,   -- ALLOW or DENY
    http_method text        NOT NULL,
    path        text        NOT NULL,   -- the endpoint's pattern, e.g. /api/v1/customers/{id}
    times       bigint      NOT NULL DEFAULT 0,
    first_seen  timestamptz NOT NULL DEFAULT now(),
    last_seen   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (role_code, menu, action, decision, http_method, path)
);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE ON app.permission_shadow TO ibs_app;
    END IF;
END $$;
