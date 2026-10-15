package com.ikonex.ibs_api.analytics.report;

import com.ikonex.ibs_api.analytics.report.AnalyticsReport.Target;
import com.ikonex.ibs_api.analytics.report.AnalyticsReport.Targets;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Monthly targets (analytics_targets). A target is a goal a company sets for a month, for
 * every router or for one. Progress is read from the same revenue and subscriber measures
 * the report shows; setting a target changes nothing but the target.
 * <p>
 * Revenue collected = general-ledger revenue of the month, as the Revenue card.
 * New subscribers = as the New subscribers panel. The suggestion is the monthly average
 * of the three months before.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalyticsTargetService {

    public static final String REVENUE_COLLECTED = "REVENUE_COLLECTED";
    public static final String NEW_SUBSCRIBERS = "NEW_SUBSCRIBERS";
    private static final List<String> METRICS = List.of(REVENUE_COLLECTED, NEW_SUBSCRIBERS);
    private static final BigDecimal MAX_TARGET = new BigDecimal("999999999999.99");

    private final AnalyticsReportRepository repository;
    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    public record SetTargetRequest(String metric, String month, BigDecimal value) {
    }

    private record Stored(String id, BigDecimal value, Instant updatedAt, String updatedBy) {
    }

    /** Both targets for the month (the current month when none is given), set or not. */
    public Targets targets(AnalyticsQuery q, String monthRaw) {
        YearMonth month = month(q, monthRaw);
        Map<String, Stored> stored = stored(q, month);
        boolean editable = stored != null && q.companyCode() != null && !month.isBefore(YearMonth.from(q.today()));
        List<Target> targets = new ArrayList<>();
        for (String metric : METRICS) {
            targets.add(target(q, month, metric, stored == null ? null : stored.get(metric), editable));
        }
        return new Targets(AnalyticsReportService.context(q), month.toString(), targets);
    }

    /** Sets or replaces one target. Idempotent: the key is company + metric + month + router. */
    public Target setTarget(AnalyticsQuery q, SetTargetRequest request) {
        if (request == null || request.metric() == null || !METRICS.contains(request.metric().trim().toUpperCase())) {
            throw AnalyticsQueryResolver.bad("metric", "must be one of " + METRICS);
        }
        String metric = request.metric().trim().toUpperCase();
        YearMonth month = month(q, request.month());
        if (month.isBefore(YearMonth.from(q.today()))) {
            throw AnalyticsQueryResolver.bad("month", "a past month's target cannot be changed");
        }
        BigDecimal value = request.value();
        if (value == null || value.signum() < 0 || value.compareTo(MAX_TARGET) > 0) {
            throw AnalyticsQueryResolver.bad("value", "must be 0 or more");
        }
        if (NEW_SUBSCRIBERS.equals(metric) && value.stripTrailingZeros().scale() > 0) {
            throw AnalyticsQueryResolver.bad("value", "a subscriber target is a whole number");
        }
        if (q.companyCode() == null) {
            throw new ApiException("COMPANY_REQUIRED: choose a company before setting a target", HttpStatus.CONFLICT);
        }
        String user = SecurityUtils.getCurrentUsername();
        try {
            new NamedParameterJdbcTemplate(jdbcTemplate).update("""
                    INSERT INTO analytics_targets (tenant_id, company_id, metric, target_month, router_id,
                                                   target_value, created_by, updated_by)
                    SELECT c.id, c.code, :metric, :month, CAST(:router AS bigint), :value, :user, :user
                    FROM companies c WHERE c.code = :company
                    ON CONFLICT (tenant_id, metric, target_month, (COALESCE(router_id, 0)))
                    DO UPDATE SET target_value = EXCLUDED.target_value,
                                  updated_by = EXCLUDED.updated_by,
                                  updated_at = now()
                    """, new MapSqlParameterSource()
                    .addValue("metric", metric)
                    .addValue("month", Date.valueOf(month.atDay(1)))
                    .addValue("router", q.routerId())
                    .addValue("value", value.setScale(2, RoundingMode.HALF_UP))
                    .addValue("user", user)
                    .addValue("company", q.companyCode()));
        } catch (DataAccessException ex) {
            // row security refuses a write made outside the company's own context
            // (a SYSADMIN on "all companies" who only named the company in the query)
            log.error("Analytics target not saved company={} metric={} month={}", q.companyCode(), metric, month, ex);
            throw new ApiException("TARGET_NOT_SAVED: switch to the company this target is for, then set it again",
                    HttpStatus.CONFLICT);
        }
        auditLogService.log(user, AuditModules.ANALYTICS, "Targets", AuditModules.Action.PUT,
                "Set " + metric + " target for " + month + (q.routerId() == null ? "" : " router " + q.routerId())
                        + " to " + value.toPlainString(),
                "/api/v1/analytics/targets", true);
        Map<String, Stored> stored = stored(q, month);
        return target(q, month, metric, stored == null ? null : stored.get(metric), true);
    }

    private Target target(AnalyticsQuery q, YearMonth month, String metric, Stored stored, boolean editable) {
        boolean money = REVENUE_COLLECTED.equals(metric);
        LocalDate first = month.atDay(1);
        LocalDate last = month.atEndOfMonth().isAfter(q.today()) ? q.today() : month.atEndOfMonth();
        BigDecimal achieved = first.isAfter(q.today()) ? BigDecimal.ZERO : measure(q.withDates(first, last), money);
        // the three whole months before, averaged per month
        BigDecimal before = measure(q.withDates(month.minusMonths(3).atDay(1), month.minusMonths(1).atEndOfMonth()), money);
        BigDecimal suggestion = before.divide(BigDecimal.valueOf(3), money ? 2 : 0, RoundingMode.HALF_UP);
        BigDecimal value = stored == null ? null : stored.value();
        String progress = value == null || value.signum() == 0 ? null
                : achieved.multiply(BigDecimal.valueOf(100)).divide(value, 2, RoundingMode.HALF_UP).toPlainString();
        return new Target(stored == null ? null : stored.id(), metric, month.toString(), q.routerId(),
                format(value, money), money ? q.currency() : "COUNT", format(achieved, money), progress,
                format(suggestion, money), stored == null ? null : stored.updatedAt(),
                stored == null ? null : stored.updatedBy(), editable);
    }

    private BigDecimal measure(AnalyticsQuery range, boolean money) {
        if (money) {
            return repository.revenueTotals(range).revenue();
        }
        return BigDecimal.valueOf(repository.newSubscriberSeries(range).values().stream()
                .mapToLong(Long::longValue).sum());
    }

    private static String format(BigDecimal value, boolean money) {
        if (value == null) {
            return null;
        }
        return money ? value.setScale(2, RoundingMode.HALF_UP).toPlainString()
                : value.setScale(0, RoundingMode.HALF_UP).toPlainString();
    }

    /** Stored targets by metric; null when they cannot be read (the page still shows progress). */
    private Map<String, Stored> stored(AnalyticsQuery q, YearMonth month) {
        Map<String, Stored> out = new HashMap<>();
        if (q.companyCode() == null) {
            return out;
        }
        try {
            new NamedParameterJdbcTemplate(jdbcTemplate).query("""
                    SELECT t.id, t.metric, t.target_value, t.updated_at, t.updated_by
                    FROM analytics_targets t
                    WHERE t.company_id = :company AND t.target_month = :month
                      AND COALESCE(t.router_id, 0) = COALESCE(CAST(:router AS bigint), 0)
                    """, new MapSqlParameterSource()
                    .addValue("company", q.companyCode())
                    .addValue("month", Date.valueOf(month.atDay(1)))
                    .addValue("router", q.routerId()),
                    rs -> {
                        out.put(rs.getString("metric"), new Stored(rs.getString("id"),
                                rs.getBigDecimal("target_value"), rs.getTimestamp("updated_at").toInstant(),
                                rs.getString("updated_by")));
                    });
            return out;
        } catch (DataAccessException ex) {
            log.error("Analytics targets unreadable company={} month={}", q.companyCode(), month, ex);
            return null;
        }
    }

    private static YearMonth month(AnalyticsQuery q, String raw) {
        if (raw == null || raw.isBlank()) {
            return YearMonth.from(q.today());
        }
        try {
            return YearMonth.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw AnalyticsQueryResolver.bad("month", "must be a month as YYYY-MM");
        }
    }
}
