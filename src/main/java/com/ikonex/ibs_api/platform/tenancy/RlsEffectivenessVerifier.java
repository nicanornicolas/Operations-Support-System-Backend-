package com.ikonex.ibs_api.platform.tenancy;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class RlsEffectivenessVerifier {
    private final JdbcTemplate jdbcTemplate;

    @EventListener(ApplicationReadyEvent.class)
    public void verify() {
        try {
            verifyRole();
            verifyForceRowLevelSecurity();
            reportCoverage();
        } catch (DataAccessException ex) {
            // advisory only; the catalog queries exist on PostgreSQL, not on the H2 test database
            log.info("RlsEffectivenessVerifier: skipped ({})", ex.getClass().getSimpleName());
        }
    }

    /** How far row security has got. Report only: the waves are released one module at a time. */
    private void reportCoverage() {
        Integer secured = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
             WHERE n.nspname = 'public' AND c.relkind = 'r' AND c.relrowsecurity AND c.relforcerowsecurity
            """, Integer.class);
        List<String> open = jdbcTemplate.queryForList("SELECT table_name FROM app.rls_gaps()", String.class);
        log.info("ROW_SECURITY tables_secured={} tables_open={} open={}", secured, open.size(), open);
    }

    private void verifyRole() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
            "SELECT rolname, rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user");
        if (rows.isEmpty()) {
            log.warn("RlsEffectivenessVerifier: could not resolve current_user role");
            return;
        }
        Map<String, Object> row = rows.get(0);
        Boolean superuser = (Boolean) row.get("rolsuper");
        Boolean bypassRls = (Boolean) row.get("rolbypassrls");
        if (Boolean.TRUE.equals(superuser)) {
            log.warn("RlsEffectivenessVerifier: current_user '{}' is superuser — RLS is not enforced", row.get("rolname"));
        }
        if (Boolean.TRUE.equals(bypassRls)) {
            log.warn("RlsEffectivenessVerifier: current_user '{}' has BYPASSRLS — RLS is not enforced", row.get("rolname"));
        }
    }

    private void verifyForceRowLevelSecurity() {
        List<Map<String, Object>> softRlsTables = jdbcTemplate.queryForList("""
            SELECT c.relname
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = 'public'
              AND c.relkind = 'r'
              AND c.relrowsecurity = true
              AND c.relforcerowsecurity = false
            """);
        if (!softRlsTables.isEmpty()) {
            log.warn("RlsEffectivenessVerifier: {} tables have RLS enabled but FORCE ROW LEVEL SECURITY disabled: {}",
                softRlsTables.size(),
                softRlsTables.stream().map(m -> (String) m.get("relname")).toList());
        }
    }
}
