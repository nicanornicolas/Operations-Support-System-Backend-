package com.ikonex.ibs_api.analytics.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.ikonex.ibs_api.session.repository.JdbcLiveSessionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Opt-in: runs every analytics read against a real PostgreSQL copy (read-only session).
 * ANALYTICS_DB_URL=jdbc:postgresql://localhost:5433/ibsdb_rehearsal ./mvnw test -Dtest=AnalyticsReportLiveCheck
 */
@EnabledIfEnvironmentVariable(named = "ANALYTICS_DB_URL", matches = ".+")
class AnalyticsReportLiveCheck {

    @Test
    void everyPanelReads() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                System.getenv("ANALYTICS_DB_URL") + "?options=-c%20default_transaction_read_only=on",
                System.getenv().getOrDefault("ANALYTICS_DB_USER", "ibsuser"),
                System.getenv().getOrDefault("ANALYTICS_DB_PASSWORD", "ibspass"));
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        AnalyticsReportRepository repository = new AnalyticsReportRepository(jdbc);
        AnalyticsReportService service = new AnalyticsReportService(repository, new JdbcLiveSessionRepository(jdbc));
        ReflectionTestUtils.setField(service, "outageDetectionEnabled", true);
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        System.out.println("== ONLINE BY ROUTER " + new JdbcLiveSessionRepository(jdbc).onlineByRouter(null));
        String company = System.getenv("ANALYTICS_COMPANY");
        String router = System.getenv("ANALYTICS_ROUTER");
        LocalDate today = LocalDate.parse(System.getenv().getOrDefault("ANALYTICS_TODAY", LocalDate.now().toString()));
        String[][] cases = {
                {"MONTHLY", null, null, null}, {"DAILY", null, null, null}, {"YEARLY", null, null, "MONTH"},
                {null, "2026-09-10", "2026-09-26", "WEEK"}};
        for (String[] c : cases) {
            AnalyticsQuery q = AnalyticsQueryResolver.resolve(company, router == null ? null : Long.valueOf(router),
                    router == null ? null : "router", new AnalyticsQueryResolver.Params(null, c[0], c[1], c[2], null,
                            "ALL", c[3]), ZoneId.of("Africa/Nairobi"), "KES", today);
            String csv = new AnalyticsCsvExport(repository, service).export(q).content();
            System.out.println("== CSV " + q.period() + "\n" + csv.substring(0, Math.min(csv.length(), 900)));
            System.out.println("== TARGETS " + json.writeValueAsString(
                    new AnalyticsTargetService(repository, jdbc, null).targets(q, null)));
            Object[] sections = {service.summary(q), service.revenue(q), service.subscribers(q), service.network(q),
                    service.routers(q), service.topPackages(q, 50), service.topCustomers(q, 50)};
            for (Object section : sections) {
                String body = json.writeValueAsString(section);
                System.out.println("== " + q.period() + " " + q.from() + ".." + q.to() + " " + section.getClass().getSimpleName()
                        + " " + (body.length() > 1500 ? body.substring(0, 1500) + "…" : body));
                org.junit.jupiter.api.Assertions.assertFalse(body.contains("SOURCE_ERROR"), body);
            }
        }
    }
}
