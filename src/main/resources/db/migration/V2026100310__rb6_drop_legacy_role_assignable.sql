-- =============================================================================
-- RB-6 — retire the legacy system-user delegation table.
--
-- `system_user_role_assignable` was added by V2026100301 (pre-RBAC) and is
-- superseded by `role_assignable` (keyed on role_key) plus RoleAssignableRepository.
-- No application code references it any more (grep of src/main is empty); it is
-- dead schema. This drops it.
--
-- Additive/removal only; numbered after V2026100309. Never edit an applied migration.
-- =============================================================================

DROP TABLE IF EXISTS system_user_role_assignable;
