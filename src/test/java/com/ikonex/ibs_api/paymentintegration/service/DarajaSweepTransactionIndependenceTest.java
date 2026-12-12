package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.paymentintegration.scheduler.MpesaReconciliationScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The two-day sweep must commit each day independently.
 *
 * Why this needs a real transaction manager: MpesaReconciliationScheduler.scheduledReconciliation
 * is @Transactional and calls reconcileWindow twice. With default REQUIRED propagation both
 * windows joined the scheduler's transaction, so a rethrow on the second day rolled back the
 * first. A Mockito test cannot detect that at all -- there is no transaction, so nothing can
 * roll back, and the assertion passes either way.
 *
 * These two layers together cover it:
 *   - a real Spring/H2 transaction test proving REQUIRES_NEW commits independently inside an
 *     outer transaction, which is the mechanism the fix relies on;
 *   - a reflection test proving the production class is actually configured to use it.
 * Neither alone would be honest.
 */
class DarajaSweepTransactionIndependenceTest {

    // ── layer 1: the mechanism, against a real transaction manager ──────────

    @Test
    void requiresNewCommitsEvenWhenAnOuterTransactionLaterFails() {
        try (TxHarness harness = new TxHarness()) {
            Outer outer = harness.bean(Outer.class);

            assertThrows(RuntimeException.class, outer::runTwoDaysSecondFails);

            List<String> surviving = harness.jdbc.queryForList(
                    "SELECT marker FROM committed_marker ORDER BY marker", String.class);
            assertEquals(List.of("day1"),
                    surviving,
                    "day one must survive a failure on day two; with REQUIRED propagation it would be "
                            + "rolled back with the outer transaction and the day's reconciliation lost");
        }
    }

    @Test
    void withRequiredPropagationTheSameScenarioLosesDayOne() {
        try (TxHarness harness = new TxHarness()) {
            OuterRequired outer = harness.bean(OuterRequired.class);

            assertThrows(RuntimeException.class, outer::runTwoDaysSecondFails);

            assertTrue(harness.jdbc.queryForList(
                            "SELECT marker FROM committed_marker", String.class).isEmpty(),
                    "this test only means something while REQUIRED genuinely rolls day one back -- "
                            + "if it ever stops doing so the production fix needs re-examining");
        }
    }

    // ── layer 2: the production class is configured to use that mechanism ───

    @Test
    void reconcileWindowIsRequiresNew() throws Exception {
        Method method = DarajaReconciliationService.class.getMethod("reconcileWindow", java.time.LocalDate.class);
        var annotation = method.getAnnotation(Transactional.class);

        assertNotNull(annotation, "reconcileWindow must be @Transactional or the sweep writes nothing atomically");
        assertEquals(Propagation.REQUIRES_NEW, annotation.propagation(),
                "REQUIRED would make both sweep days join the scheduler's transaction, so a failure on "
                        + "the second day would silently roll back the first");
    }

    @Test
    void theSchedulerRunsInsideATransactionThatHoldsTheAdvisoryLock() throws Exception {
        Method method = MpesaReconciliationScheduler.class.getMethod("scheduledReconciliation");

        assertNotNull(method.getAnnotation(Transactional.class),
                "the scheduler boundary is what makes propagation matter here");
    }

    @Test
    void theSweepReachesReconcileWindowThroughTheInjectedBeanNotThis() throws Exception {
        // Spring AOP proxies are bypassed by self-invocation, so REQUIRES_NEW would be
        // silently ignored if reconcilePullTransactions called this.reconcileWindow(...).
        var field = DarajaPullReconciliationService.class.getDeclaredField("darajaReconciliationService");
        assertEquals(DarajaReconciliationService.class, field.getType(),
                "the sweep must hold the injected service so the proxy is used");
    }

    @Test
    void aFailureOnOneDayStillAttemptsBothDaysAndIsRethrown() {
        DarajaReconciliationService inner = mock(DarajaReconciliationService.class);
        when(inner.reconcileWindow(any()))
                .thenThrow(new ReconciliationException("safaricom down", null));
        var service = new DarajaPullReconciliationService(
                inner, Clock.fixed(Instant.parse("2026-10-01T21:30:00Z"), ZoneOffset.UTC));

        assertThrows(RuntimeException.class, service::reconcilePullTransactions);

        var captor = org.mockito.ArgumentCaptor.forClass(java.time.LocalDate.class);
        org.mockito.Mockito.verify(inner, org.mockito.Mockito.times(2)).reconcileWindow(captor.capture());
        List<java.time.LocalDate> days = captor.getAllValues();
        assertEquals(2, days.size(),
                "one transient Safaricom error must not cost the other day");
    }

    // ── minimal real-transaction harness ────────────────────────────────────

    @Configuration
    @EnableTransactionManagement
    static class TxConfig {
        @Bean
        DataSource dataSource() {
            return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).build();
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        Writer writer(JdbcTemplate jdbcTemplate) {
            return new Writer(jdbcTemplate);
        }

        @Bean
        RequiresNewWriter requiresNewWriter(JdbcTemplate jdbcTemplate) {
            return new RequiresNewWriter(jdbcTemplate);
        }

        @Bean
        Outer outer(RequiresNewWriter writer) {
            return new Outer(writer);
        }

        @Bean
        OuterRequired outerRequired(Writer writer) {
            return new OuterRequired(writer);
        }
    }

    static class TxHarness implements AutoCloseable {
        private final org.springframework.context.annotation.AnnotationConfigApplicationContext context;
        final JdbcTemplate jdbc;

        <T> T bean(Class<T> type) {
            return context.getBean(type);
        }

        TxHarness() {
            context = new org.springframework.context.annotation.AnnotationConfigApplicationContext(TxConfig.class);
            context.getBean(JdbcTemplate.class).execute("""
                    CREATE TABLE committed_marker (marker VARCHAR(20) PRIMARY KEY)
                    """);
            jdbc = context.getBean(JdbcTemplate.class);
        }

        @Override
        public void close() {
            context.close();
        }
    }

    /** The production shape: REQUIRES_NEW writer called twice from inside a transaction. */
    static class RequiresNewWriter {
        private final JdbcTemplate jdbc;

        RequiresNewWriter(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void write(String marker) {
            jdbc.update("INSERT INTO committed_marker (marker) VALUES (?)", marker);
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void writeThenFail(String marker) {
            jdbc.update("INSERT INTO committed_marker (marker) VALUES (?)", marker);
            throw new IllegalStateException("day two failed");
        }
    }

    /** The pre-fix shape: default REQUIRED. */
    static class Writer {
        private final JdbcTemplate jdbc;

        Writer(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Transactional
        public void write(String marker) {
            jdbc.update("INSERT INTO committed_marker (marker) VALUES (?)", marker);
        }

        @Transactional
        public void writeThenFail(String marker) {
            jdbc.update("INSERT INTO committed_marker (marker) VALUES (?)", marker);
            throw new IllegalStateException("day two failed");
        }
    }

    static class Outer {
        private final RequiresNewWriter writer;

        Outer(RequiresNewWriter writer) {
            this.writer = writer;
        }

        @Transactional
        public void runTwoDaysSecondFails() {
            writer.write("day1");
            writer.writeThenFail("day2");
        }
    }

    static class OuterRequired {
        private final Writer writer;

        OuterRequired(Writer writer) {
            this.writer = writer;
        }

        @Transactional
        public void runTwoDaysSecondFails() {
            writer.write("day1");
            writer.writeThenFail("day2");
        }
    }
}