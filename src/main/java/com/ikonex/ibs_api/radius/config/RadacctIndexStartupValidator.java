package com.ikonex.ibs_api.radius.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Verifies the three radacct expression indexes exist and are {@code indisvalid}.
 *
 * They are no longer created by any unconditional migration. {@code V2026093014} was
 * withdrawn because it built them with a plain CREATE INDEX, which holds a SHARE lock on
 * radacct for the whole build and blocks FreeRADIUS writes -- on the table whose lost
 * accounting writes this work exists to prevent. Populated databases now get them from
 * scripts/db/radacct_concurrent_indexes.sql, run out-of-band by an operator.
 *
 * That makes them something the application has to notice, because nothing in the
 * migration chain guarantees them any more:
 *
 * - Without {@code idx_radacct_acctupdatetime}, the 10-second ingest cursor
 *   seq-scans radacct, which grows without bound.
 * - Without the two UPPER() expression indexes, the live-sessions page seq-scans radacct
 *   once per hotspot row.
 *
 * {@code indisvalid = false} is the specific state a failed CREATE INDEX CONCURRENTLY
 * leaves behind, and it is worse than a missing index: the index exists so the planner
 * may use it, but cannot serve reads. Such an index must be dropped and the build retried.
 *
 * Throws when Flyway is enabled (production semantics), warns when it is not, because
 * dev and prodcopy run against schemas that may legitimately predate this.
 */
@Slf4j
@Component
@Order(5)
@RequiredArgsConstructor
public class RadacctIndexStartupValidator implements ApplicationRunner {

    /**
     * No substitute exists for either: a plain btree on username / callingstationid cannot
     * serve a UPPER() predicate, so without these the live-sessions never_reported probe and
     * the Payments Received connection classifier fall back to a sequential scan of radacct
     * once per hotspot row / per ledger row.
     */
    static final List<String> REQUIRED_INDEXES = List.of(
            "idx_radacct_username_upper",
            "idx_radacct_callingstationid_upper");

    /**
     * An optimisation, not a fix. radacct_updatetime_idx (plain btree on acctupdatetime)
     * already exists, and a btree on the leading column of a row comparison can serve
     * (acctupdatetime, radacctid) > (?, ?). The composite only removes the per-row radacctid
     * filter within a timestamp group -- which does occur, since FreeRADIUS writes several
     * accounting records per session with an identical acctupdatetime.
     *
     * So its absence is worth reporting but must not stop a deployment.
     */
    static final List<String> RECOMMENDED_INDEXES = List.of("idx_radacct_acctupdatetime");

    private final JdbcTemplate jdbcTemplate;

    @Value("${spring.flyway.enabled:true}")
    private boolean flywayEnabled;

    @Override
    public void run(ApplicationArguments args) {
        Map<String, Boolean> invalid;
        List<String> missing;
        List<String> present;
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT c.relname AS index_name, i.indisvalid AS is_valid
                      FROM pg_class c
                      JOIN pg_index i ON i.indexrelid = c.oid
                      JOIN pg_class t ON t.oid = i.indrelid
                     WHERE t.relname = 'radacct'
                    """);
            Map<String, Boolean> validByName = new java.util.HashMap<>();
            for (Map<String, Object> row : rows) {
                validByName.put(String.valueOf(row.get("index_name")),
                        Boolean.TRUE.equals(row.get("is_valid"))
                                || "t".equals(String.valueOf(row.get("is_valid"))));
            }
            var all = new java.util.ArrayList<String>(REQUIRED_INDEXES);
            all.addAll(RECOMMENDED_INDEXES);
            present = all.stream().filter(validByName::containsKey).toList();
            invalid = all.stream()
                    .filter(name -> Boolean.FALSE.equals(validByName.get(name)))
                    .collect(java.util.stream.Collectors.toMap(name -> name, name -> true));
            missing = REQUIRED_INDEXES.stream().filter(name -> !validByName.containsKey(name)).toList();
        } catch (DataAccessException e) {
            if (!flywayEnabled) {
                log.info("radacct index validation skipped: radacct is unavailable while Flyway is disabled.");
                return;
            }
            throw e;
        }

        var invalidRequired = REQUIRED_INDEXES.stream().filter(invalid::containsKey).toList();
        if (!invalidRequired.isEmpty()) {
            String message = "radacct index(es) exist but are INVALID: " + invalidRequired
                    + ". A CREATE INDEX CONCURRENTLY build failed or was interrupted; an invalid index "
                    + "cannot serve reads. DROP INDEX CONCURRENTLY each one and re-run "
                    + "scripts/db/radacct_concurrent_indexes.sql.";
            if (flywayEnabled) {
                throw new IllegalStateException(message);
            }
            log.warn("{}", message);
            return;
        }

        if (!missing.isEmpty()) {
            String message = "radacct is missing REQUIRED index(es) " + missing + ". Without them the "
                    + "live-sessions never_reported probe and the Payments Received connection classifier "
                    + "sequential-scan radacct once per row, on a table that grows without bound. Run "
                    + "scripts/db/radacct_concurrent_indexes.sql during an off-peak window (idempotent).";
            if (flywayEnabled) {
                throw new IllegalStateException(message);
            }
            log.warn("{}", message);
            return;
        }

        List<String> absentRecommended = RECOMMENDED_INDEXES.stream().filter(name -> !present.contains(name)).toList();
        if (!absentRecommended.isEmpty()) {
            log.info("radacct optional index(es) {} absent. This is an optimisation, not a defect: "
                            + "radacct_updatetime_idx on acctupdatetime alone already keeps the ingest "
                            + "cursor off a sequential scan.", absentRecommended);
        }

        log.info("radacct index validation passed: both required expression indexes are present and valid.");
    }
}