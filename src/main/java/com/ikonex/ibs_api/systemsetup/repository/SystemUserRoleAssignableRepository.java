package com.ikonex.ibs_api.systemsetup.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SystemUserRoleAssignableRepository {
    private final JdbcTemplate jdbc;

    public SystemUserRoleAssignableRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean isAssignable(String assignerRole, String targetRole) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM system_user_role_assignable
                WHERE assigner_role = ? AND target_role = ?
                """, Integer.class, assignerRole, targetRole);
        return count != null && count > 0;
    }
}
