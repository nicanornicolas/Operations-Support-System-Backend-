-- System-user role values are the six legacy codes defined by the RB-0 contract.
-- Role display names remain aliases in application code and never enter users.role.
UPDATE users
SET role = CASE UPPER(BTRIM(role))
    WHEN 'SYSADMIN' THEN 'SYSADMIN'
    WHEN 'ADMIN' THEN '01'
    WHEN '01' THEN '01'
    WHEN 'MANAGEMENT' THEN '02'
    WHEN 'CUSTOMER_SERVICE' THEN '02'
    WHEN '02' THEN '02'
    WHEN 'FINANCE_MANAGER' THEN '03'
    WHEN '03' THEN '03'
    WHEN 'FINANCE_OFFICER' THEN '04'
    WHEN 'NETWORK_PARTNER' THEN '04'
    WHEN 'INVESTOR' THEN '04'
    WHEN '04' THEN '04'
    WHEN 'CUSTOMER' THEN '05'
    WHEN '05' THEN '05'
    ELSE role
END
WHERE UPPER(BTRIM(role)) IN (
    'SYSADMIN', 'ADMIN', '01', 'MANAGEMENT', 'CUSTOMER_SERVICE', '02',
    'FINANCE_MANAGER', '03', 'FINANCE_OFFICER', 'NETWORK_PARTNER', 'INVESTOR', '04', 'CUSTOMER', '05'
);

-- Collapse the legacy role catalog into the same six canonical codes. Preserve
-- each removed role's menu grants by OR-merging them into its canonical row.
INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT target.idxno, old_permission.menu_item_id,
       old_permission.can_view, old_permission.can_create,
       old_permission.can_edit, old_permission.can_delete
FROM role_menu_permissions old_permission
JOIN roles source ON source.idxno = old_permission.role_id
JOIN roles target ON target.role_code = '02'
WHERE UPPER(source.name) = 'CUSTOMER SERVICE'
ON CONFLICT (role_id, menu_item_id) DO UPDATE SET
    can_view = role_menu_permissions.can_view OR EXCLUDED.can_view,
    can_create = role_menu_permissions.can_create OR EXCLUDED.can_create,
    can_edit = role_menu_permissions.can_edit OR EXCLUDED.can_edit,
    can_delete = role_menu_permissions.can_delete OR EXCLUDED.can_delete;

DELETE FROM roles WHERE UPPER(name) = 'CUSTOMER SERVICE';

INSERT INTO role_menu_permissions (role_id, menu_item_id, can_view, can_create, can_edit, can_delete)
SELECT target.idxno, old_permission.menu_item_id,
       old_permission.can_view, old_permission.can_create,
       old_permission.can_edit, old_permission.can_delete
FROM role_menu_permissions old_permission
JOIN roles source ON source.idxno = old_permission.role_id
JOIN roles target ON target.role_code = 'INVESTOR'
WHERE UPPER(source.role_code) = 'FIN'
ON CONFLICT (role_id, menu_item_id) DO UPDATE SET
    can_view = role_menu_permissions.can_view OR EXCLUDED.can_view,
    can_create = role_menu_permissions.can_create OR EXCLUDED.can_create,
    can_edit = role_menu_permissions.can_edit OR EXCLUDED.can_edit,
    can_delete = role_menu_permissions.can_delete OR EXCLUDED.can_delete;

DELETE FROM roles WHERE UPPER(role_code) = 'FIN';
UPDATE roles SET role_code = '03', name = 'FINANCE_MANAGER'
WHERE UPPER(role_code) = 'FINM';

UPDATE roles SET name = 'ADMIN', description = 'System administration', role_code = '01'
WHERE UPPER(name) = 'ADMIN';
UPDATE roles SET name = 'MANAGEMENT', role_code = '02'
WHERE role_code = '02';
UPDATE roles SET name = 'NETWORK_PARTNER', role_code = '04'
WHERE UPPER(name) = 'NETWORK PARTNER' OR UPPER(role_code) = 'INVESTOR';
UPDATE roles SET name = 'CUSTOMER', role_code = '05'
WHERE UPPER(name) = 'CUSTOMER';
INSERT INTO roles (name, description, role_code)
VALUES ('SYSADMIN', 'Platform system administrator', 'SYSADMIN')
ON CONFLICT (role_code) DO NOTHING;

ALTER TABLE roles
    ADD CONSTRAINT ck_roles_role_code_canonical
    CHECK (role_code IN ('SYSADMIN', '01', '02', '03', '04', '05'));

ALTER TABLE users
    ADD CONSTRAINT ck_users_role_canonical
    CHECK (role IN ('SYSADMIN', '01', '02', '03', '04', '05'));

-- Assignment policy is data so it can be audited and changed without changing
-- the legacy role column's value vocabulary.
CREATE TABLE system_user_role_assignable (
    assigner_role varchar(20) NOT NULL CHECK (assigner_role IN ('SYSADMIN', '01')),
    target_role varchar(20) NOT NULL CHECK (target_role IN ('01', '02', '03', '04')),
    PRIMARY KEY (assigner_role, target_role)
);

INSERT INTO system_user_role_assignable (assigner_role, target_role) VALUES
    ('SYSADMIN', '01'), ('SYSADMIN', '02'), ('SYSADMIN', '03'), ('SYSADMIN', '04'),
    ('01', '02'), ('01', '03'), ('01', '04');
