package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.RoleKeys;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The D-RB5 delegation matrix: which {@code role_key} may assign which, backed by the
 * {@code role_assignable} table (RB-0) rather than a rank hierarchy.
 *
 * <p>Both arguments may be any role label the application holds (alpha alias, stored
 * compatibility code, or canonical {@code role_key}); each is resolved through
 * {@link RoleKeys} before the lookup, so callers do not need to normalise first.
 * Anything unrecognised, or absent from the matrix, is not assignable (fail closed).
 */
@Repository
public class RoleAssignableRepository {

    private final JdbcTemplate jdbc;

    public RoleAssignableRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean isAssignable(String assignerRole, String targetRole) {
        String assignerKey = RoleKeys.resolve(assignerRole).orElse(null);
        String targetKey = RoleKeys.resolve(targetRole).orElse(null);
        if (assignerKey == null || targetKey == null) {
            return false;
        }
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM role_assignable
                WHERE assigner_role_key = ? AND assignable_role_key = ?
                """, Integer.class, assignerKey, targetKey);
        return count != null && count > 0;
    }
}
