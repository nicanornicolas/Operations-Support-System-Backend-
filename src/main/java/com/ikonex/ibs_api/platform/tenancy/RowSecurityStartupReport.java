package com.ikonex.ibs_api.platform.tenancy;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * At startup, says out loud whether the database protects one company's data from another:
 * <ul>
 *   <li>the database user the application connects as must NOT be a superuser
 *       (a superuser skips row security entirely);</li>
 *   <li>{@code app.rls_gaps()} lists company tables without row security; it should be empty.</li>
 * </ul>
 * With {@code tenancy.rls.fail-on-gaps=true} (env TENANCY_RLS_FAIL_ON_GAPS) the application refuses
 * to start while either problem exists. Default: report only.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RowSecurityStartupReport implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    @Value("${tenancy.rls.fail-on-gaps:false}")
    private boolean failOnGaps;

    @Override
    public void run(ApplicationArguments args) {
        Report report;
        try {
            report = tenantRunner.callAsPlatform("startup:row-security-report", this::read);
        } catch (DataAccessException e) {
            log.warn("ROW_SECURITY report unavailable: {}", e.getMostSpecificCause().getMessage());
            return;
        }

        if (report.superuser()) {
            log.warn("ROW_SECURITY OFF: the application connects as '{}', a database SUPERUSER. "
                    + "Row security is skipped for every table; company separation relies on the application code only. "
                    + "Connect as ibs_app (SPRING_DATASOURCE_USERNAME).", report.user());
        } else {
            log.info("ROW_SECURITY database user '{}' is not a superuser: row security applies.", report.user());
        }

        if (report.gaps().isEmpty()) {
            log.info("ROW_SECURITY every company table is protected (app.rls_gaps() is empty).");
        } else {
            log.warn("ROW_SECURITY {} company table(s) NOT protected: {}", report.gaps().size(), String.join(", ", report.gaps()));
        }

        if (failOnGaps && (report.superuser() || !report.gaps().isEmpty())) {
            throw new IllegalStateException("tenancy.rls.fail-on-gaps=true: the database does not fully protect company data "
                    + "(superuser=" + report.superuser() + ", unprotected tables=" + report.gaps().size() + ")");
        }
    }

    private Report read() {
        String user = jdbcTemplate.queryForObject("SELECT current_user", String.class);
        Boolean superuser = jdbcTemplate.queryForObject(
                "SELECT rolsuper FROM pg_roles WHERE rolname = current_user", Boolean.class);
        List<String> gaps = jdbcTemplate.queryForList(
                "SELECT table_name || ' (' || problem || ')' FROM app.rls_gaps()", String.class);
        return new Report(user, Boolean.TRUE.equals(superuser), gaps);
    }

    private record Report(String user, boolean superuser, List<String> gaps) {
    }
}