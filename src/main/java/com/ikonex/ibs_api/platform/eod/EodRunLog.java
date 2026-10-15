package com.ikonex.ibs_api.platform.eod;

import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * The end-of-day run log (eod_runs) and the lease that keeps two application instances from
 * running the batch at the same time (eod_job_lease). Both are platform tables: no company.
 */
@Component
@RequiredArgsConstructor
public class EodRunLog {

    static final String ACTOR = "job:end-of-day";

    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    public record Run(LocalDate businessDate, String step, String status, long rowsAffected,
                      OffsetDateTime startedAt, OffsetDateTime finishedAt, int attempts, String error, String runBy) {
    }

    /** Takes the lease when nobody holds it (or the holder's lease ran out). */
    public boolean acquireLease(String holder, int minutes) {
        return platform(() -> jdbcTemplate.update("""
                UPDATE eod_job_lease SET holder = ?, lease_until = now() + MAKE_INTERVAL(mins => ?)
                 WHERE name = 'eod' AND (lease_until < now() OR holder = ?)
                """, holder, minutes, holder)) == 1;
    }

    public void releaseLease(String holder) {
        platform(() -> jdbcTemplate.update(
                "UPDATE eod_job_lease SET lease_until = now() WHERE name = 'eod' AND holder = ?", holder));
    }

    public void started(LocalDate date, String step, String runBy) {
        platform(() -> jdbcTemplate.update("""
                INSERT INTO eod_runs (business_date, step, status, started_at, run_by)
                VALUES (?, ?, 'RUNNING', now(), ?)
                ON CONFLICT (business_date, step) DO UPDATE
                   SET status = 'RUNNING', started_at = now(), finished_at = NULL, error = NULL,
                       rows_affected = 0, attempts = eod_runs.attempts + 1, run_by = EXCLUDED.run_by
                """, Date.valueOf(date), step, runBy));
    }

    public void done(LocalDate date, String step, long rows) {
        platform(() -> jdbcTemplate.update("""
                UPDATE eod_runs SET status = 'DONE', rows_affected = ?, finished_at = now(), error = NULL
                 WHERE business_date = ? AND step = ?
                """, rows, Date.valueOf(date), step));
    }

    public void failed(LocalDate date, String step, long rows, String error) {
        String message = error == null ? "unknown error" : error.length() > 1000 ? error.substring(0, 1000) : error;
        platform(() -> jdbcTemplate.update("""
                UPDATE eod_runs SET status = 'FAILED', rows_affected = ?, finished_at = now(), error = ?
                 WHERE business_date = ? AND step = ?
                """, rows, message, Date.valueOf(date), step));
    }

    /** The latest business date on which this step finished. */
    public Optional<LocalDate> lastDone(String step) {
        Date last = platform(() -> jdbcTemplate.queryForObject(
                "SELECT max(business_date) FROM eod_runs WHERE step = ? AND status = 'DONE'", Date.class, step));
        return Optional.ofNullable(last).map(Date::toLocalDate);
    }

    public List<Run> recent(int days) {
        return platform(() -> jdbcTemplate.query("""
                SELECT business_date, step, status, rows_affected, started_at, finished_at, attempts, error, run_by
                  FROM eod_runs
                 WHERE business_date >= CURRENT_DATE - ?
                 ORDER BY business_date DESC, started_at
                """, (rs, i) -> new Run(
                        rs.getDate("business_date").toLocalDate(),
                        rs.getString("step"),
                        rs.getString("status"),
                        rs.getLong("rows_affected"),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("finished_at", OffsetDateTime.class),
                        rs.getInt("attempts"),
                        rs.getString("error"),
                        rs.getString("run_by")), days));
    }

    private <T> T platform(java.util.function.Supplier<T> work) {
        return tenantRunner.callAsPlatform(ACTOR, work);
    }
}
