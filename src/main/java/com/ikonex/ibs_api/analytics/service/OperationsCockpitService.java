package com.ikonex.ibs_api.analytics.service;

import com.ikonex.ibs_api.analytics.dto.OperationsCockpitResponse;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.notification.entity.NotificationProvider;
import com.ikonex.ibs_api.notification.repository.NotificationProviderRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.radius.RadacctByteMath;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.session.repository.LiveSessionKpiRow;
import com.ikonex.ibs_api.session.repository.LiveSessionRepository;
import com.ikonex.ibs_api.subscriber.repository.SubscriberHubRepository;
import com.ikonex.ibs_api.settings.entity.SystemSetting;
import com.ikonex.ibs_api.settings.repository.SystemSettingRepository;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OperationsCockpitService {

    private static final long BYTES_PER_GB = 1_000_000_000L;
    private static final String AFRICASTALKING_CHANNEL = "SMS";
    private static final String AFRICASTALKING_PROVIDER = "AFRICASTALKING";
    private static final String BALANCE_LOW_THRESHOLD_KEY = "sms.balance-low-threshold";
    private static final int DEFAULT_BALANCE_THRESHOLD = 100;

    /**
     * Money received today, newest first: completed PPPoE payments and hotspot/TV payments
     * that M-Pesa confirmed (COMPLETED or PAID_*). An STK prompt is stored the moment it is
     * sent, with no amount until M-Pesa confirms it, so listing every row showed unpaid,
     * cancelled and pending prompts as "Ksh 0". A confirmed payment that still has no amount
     * takes its package price, as the callback does.
     */
    private static final String RECEIVED_PAYMENTS_SQL = """
            SELECT pp.id,
                   pp.amount,
                   pa.username AS account,
                   pp.created_at AS pay_time
              FROM pppoe_payments pp
              JOIN pppoe_accounts pa ON pp.account_id = pa.id
             WHERE pp.status = 'COMPLETED'
               AND pp.created_at >= ? AND pp.created_at < ?
               AND (CAST(? AS varchar) IS NULL OR pa.company_id = CAST(? AS varchar))
            UNION ALL
            SELECT tp.id,
                   COALESCE(tp.amount, np.price) AS amount,
                   COALESCE(tp.voucher_code, tp.mpesa_receipt) AS account,
                   tp.datecreated AS pay_time
              FROM trigger_payments tp
              LEFT JOIN net_packages np ON np.idxno = tp.package_id
             WHERE (tp.status = 'COMPLETED' OR tp.status LIKE 'PAID%%')
               AND tp.datecreated >= ? AND tp.datecreated < ?
               AND (CAST(? AS varchar) IS NULL OR tp.company_id = CAST(? AS varchar))
             ORDER BY pay_time DESC
             LIMIT %d
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ScopedQueryService scopedQueryService;
    private final CompanyRepository companyRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final TriggerPaymentRepository triggerPaymentRepository;
    private final AccountPostingRepository accountPostingRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final NotificationProviderRepository notificationProviderRepository;
    private final EncryptionUtil encryptionUtil;
    private final SystemSettingRepository systemSettingRepository;
    private final AuditLogService auditLogService;
    private final RestTemplate restTemplate;
    private final SubscriberHubRepository subscriberHubRepository;
    private final LiveSessionRepository liveSessionRepository;

    // Not readOnly: the view is audited (auditLogService.log INSERTs in this transaction),
    // and PostgreSQL rejects writes in a read-only transaction, which made every
    // cockpit request fail once the query-typing 500 was fixed.
    @Transactional
    public OperationsCockpitResponse getOperationsCockpit(String companyId) {
        String effectiveScope = scopedQueryService.resolveRequestedCompanyScope(
                companyId == null || companyId.isBlank() ? null : companyId);

        String companyName = effectiveScope == null
                ? "All Companies"
                : companyRepository.findByCode(effectiveScope)
                .map(Company::getName)
                .orElse(effectiveScope);

        String shiftName = resolveShiftName();

        // Same per-protocol counts as /sessions/live, so the cockpit and the live
        // sessions page always agree. Falls back to a plain radacct count without a split.
        LiveSessionKpiRow liveSessions;
        try {
            liveSessions = liveSessionRepository.getLiveSessionKpis(effectiveScope, null);
        } catch (Exception ex) {
            log.error("OperationsCockpit: failed to read live session KPIs (scope={})", effectiveScope, ex);
            liveSessions = null;
        }

        long onlineSubscribersCount;
        if (liveSessions != null) {
            onlineSubscribersCount = liveSessions.currentlyConnected();
        } else {
            try {
                onlineSubscribersCount = countOnlineSubscribers(effectiveScope);
            } catch (Exception ex) {
                log.error("OperationsCockpit: failed to count online subscribers (scope={})", effectiveScope, ex);
                onlineSubscribersCount = 0L;
            }
        }

        long activeSubscriptionsCount;
        try {
            activeSubscriptionsCount = countActiveSubscriptions(effectiveScope);
        } catch (Exception ex) {
            log.error("OperationsCockpit: failed to count active subscriptions (scope={})", effectiveScope, ex);
            activeSubscriptionsCount = 0L;
        }
        if (log.isDebugEnabled()) {
            log.debug("OperationsCockpit: activeSubscriptionsCount={}, onlineSubscribersCount={}, scope={}",
                    activeSubscriptionsCount, onlineSubscribersCount, effectiveScope);
        }
        // PPPoE online ÷ active PPPoE subscriptions. Dividing the all-service online
        // count by PPPoE subscriptions mixed populations (41 hotspot / 1 PPPoE = 4100%).
        double onlinePercentage = liveSessions == null
                ? 0.0
                : pppoeOnlineShare(liveSessions.pppoeCount(), activeSubscriptionsCount);

        double lastHourTrafficGb = computeLastHourTrafficGb(effectiveScope);

        LocalDateTime now = BusinessTime.nowEat();
        LocalDateTime todayFrom = now.toLocalDate().atStartOfDay();
        LocalDateTime todayTo = todayFrom.plusDays(1);
        LocalDateTime yesterdayFrom = todayFrom.minusDays(1);

        // Today so far against yesterday up to the same time of day. Comparing with the
        // whole of yesterday made every morning read as a large drop (-83% at 10:00).
        double revenueToday = sumRevenue(effectiveScope, todayFrom, todayTo);
        double revenueYesterdaySameTime = sumRevenue(effectiveScope, yesterdayFrom, now.minusDays(1));
        Double revenueTodayChangePercent = changePercent(revenueToday, revenueYesterdaySameTime);

        double mobileMoneyRevenueToday = sumMobileMoneyRevenue(effectiveScope, todayFrom, todayTo);

        long expiriesDue24hCount = countExpiriesDue24h(effectiveScope);

        List<OperationsCockpitResponse.RenewalDueItem> renewalsDue = fetchRenewalsDue(effectiveScope);

        List<OperationsCockpitResponse.RouterTrafficItem> routerTraffic = fetchRouterTraffic(effectiveScope);

        OperationsCockpitResponse.HeatmapSummary heatmap = buildHeatmap(effectiveScope);

        OperationsCockpitResponse.LivePaymentTicker liveTicker = buildLiveTicker(effectiveScope);

        List<OperationsCockpitResponse.WhatsNextItem> whatsNextQueue = buildWhatsNextQueue(effectiveScope, expiriesDue24hCount);

        PaymentResult paymentResult = fetchTodayPayments(effectiveScope, todayFrom);

        SmsResult smsResult = fetchSmsCredits();

        auditLogService.log(
                null,
                AuditModules.ANALYTICS,
                "Operations Cockpit",
                AuditModules.Action.GET,
                "View operations cockpit",
                "/api/v1/dashboard/operations-cockpit",
                false
        );

        return OperationsCockpitResponse.builder()
                .companyName(companyName)
                .shiftName(shiftName)
                .onlineSubscribersCount(onlineSubscribersCount)
                .onlineHotspotCount(liveSessions == null ? null : liveSessions.hotspotCount())
                .onlinePppoeCount(liveSessions == null ? null : liveSessions.pppoeCount())
                .onlineTvCount(liveSessions == null ? null : liveSessions.tvCount())
                .activeSubscriptionsCount(activeSubscriptionsCount)
                .onlinePercentage(onlinePercentage)
                .lastHourTrafficGb(lastHourTrafficGb)
                .revenueToday(revenueToday)
                .revenueTodayChangePercent(revenueTodayChangePercent)
                .mobileMoneyRevenueToday(mobileMoneyRevenueToday)
                .expiriesDue24hCount(expiriesDue24hCount)
                .renewalsDue(renewalsDue)
                .routerTraffic(routerTraffic)
                .whatsNextQueue(whatsNextQueue)
                .heatmap(heatmap)
                .liveTicker(liveTicker)
                .todayEventsCount(paymentResult.count)
                .todayRecentPayments(paymentResult.recent)
                .smsCreditsCount(smsResult.count)
                .smsCreditLow(smsResult.low)
                .build();
    }

    private String resolveShiftName() {
        int hour = BusinessTime.nowEat().getHour();
        if (hour >= 6 && hour <= 13) {
            return "MORNING SHIFT";
        } else if (hour >= 14 && hour <= 21) {
            return "EVENING SHIFT";
        } else {
            return "NIGHT SHIFT";
        }
    }

    private long countOnlineSubscribers(String effectiveScope) {
        String sql = """
                SELECT COUNT(DISTINCT r.username)
                  FROM radacct r
                 WHERE r.acctstoptime IS NULL
                   AND split_part(CAST(r.nasipaddress AS varchar), '/', 1) IN (
                       SELECT nd.vpn_ip
                         FROM network_device nd
                        WHERE nd.vpn_ip IS NOT NULL
                          AND (CAST(? AS varchar) IS NULL OR nd.company_id = CAST(? AS varchar))
                   )
                """;
        return jdbcTemplate.queryForObject(sql, Long.class, effectiveScope, effectiveScope);
    }

    /**
     * Share of active PPPoE subscriptions online, 0..100 to one decimal. Capped because
     * an account can stay connected briefly after its subscription lapses.
     */
    static double pppoeOnlineShare(long pppoeOnline, long activePppoeSubscriptions) {
        if (activePppoeSubscriptions <= 0) return 0.0;
        double pct = Math.round(pppoeOnline * 1000.0 / activePppoeSubscriptions) / 10.0;
        return Math.min(100.0, Math.max(0.0, pct));
    }

    /**
     * Change against the comparison amount, to one decimal. Null when there is nothing
     * to compare with (the comparison amount is zero): that is "no comparison", not 0%.
     */
    static Double changePercent(double current, double comparison) {
        if (comparison == 0.0) return null;
        return Math.round(((current - comparison) / Math.abs(comparison)) * 1000) / 10.0;
    }

    private long countActiveSubscriptions(String effectiveScope) {
        return subscriberHubRepository.countActiveSubscribers(
                effectiveScope, BusinessTime.nowEat().toLocalDate());
    }

    private double computeLastHourTrafficGb(String effectiveScope) {
        String sql = """
                SELECT ROUND(
                         (SUM(%s) + SUM(%s)) / 1000000000.0
                       , 1)
                  FROM radacct r
                 WHERE r.acctupdatetime >= NOW() - INTERVAL '1 hour'
                   AND split_part(CAST(r.nasipaddress AS varchar), '/', 1) IN (
                       SELECT nd.vpn_ip
                         FROM network_device nd
                        WHERE nd.vpn_ip IS NOT NULL
                          AND (CAST(? AS varchar) IS NULL OR nd.company_id = CAST(? AS varchar))
                   )
                """.formatted(RadacctByteMath.INPUT_TOTAL_PG, RadacctByteMath.OUTPUT_TOTAL_PG);
        Double result = jdbcTemplate.queryForObject(sql, Double.class, effectiveScope, effectiveScope);
        return result != null ? result : 0.0;
    }

    private double sumRevenue(String effectiveScope, LocalDateTime from, LocalDateTime to) {
        String[] codes = {"4100", "4200", "4130"};
        BigDecimal total = BigDecimal.ZERO;
        for (String code : codes) {
            BigDecimal val = accountPostingRepository.sumForAccountInWindowScoped(effectiveScope, code, from, to);
            if (val != null) {
                total = total.add(val);
            }
        }
        return total.abs().doubleValue();
    }

    private double sumMobileMoneyRevenue(String effectiveScope, LocalDateTime from, LocalDateTime to) {
        BigDecimal pppoe = BigDecimal.ZERO;
        String pppoeSql = """
                SELECT COALESCE(SUM(pp.amount), 0)
                  FROM pppoe_payments pp
                  JOIN pppoe_accounts pa ON pp.account_id = pa.id
                 WHERE pp.status = 'COMPLETED'
                   AND pp.created_at >= ? AND pp.created_at < ?
                   AND (CAST(? AS varchar) IS NULL OR pa.company_id = CAST(? AS varchar))
                """;
        pppoe = jdbcTemplate.queryForObject(pppoeSql, BigDecimal.class, from, to, effectiveScope, effectiveScope);

        BigDecimal trigger = BigDecimal.ZERO;
        String triggerSql = """
                SELECT COALESCE(SUM(tp.amount), 0)
                  FROM trigger_payments tp
                 WHERE (tp.status = 'COMPLETED' OR tp.status LIKE 'PAID%')
                   AND tp.datecreated >= ? AND tp.datecreated < ?
                   AND (CAST(? AS varchar) IS NULL OR tp.company_id = CAST(? AS varchar))
                """;
        trigger = jdbcTemplate.queryForObject(triggerSql, BigDecimal.class, from, to, effectiveScope, effectiveScope);

        return pppoe.add(trigger).doubleValue();
    }

    private long countExpiriesDue24h(String effectiveScope) {
        LocalDateTime eatNow = BusinessTime.nowEat();
        LocalDate tomorrow = eatNow.toLocalDate().plusDays(1);
        String sql = """
                SELECT COUNT(*)
                  FROM pppoe_subscriptions ps
                  JOIN pppoe_accounts pa ON ps.account_id = pa.id
                 WHERE ps.status = 'ACTIVE'
                   AND ps.expiry_date = ?
                   AND (CAST(? AS varchar) IS NULL OR pa.company_id = CAST(? AS varchar))
                """;
        return jdbcTemplate.queryForObject(sql, Long.class, tomorrow, effectiveScope, effectiveScope);
    }

    private List<OperationsCockpitResponse.RenewalDueItem> fetchRenewalsDue(String effectiveScope) {
        LocalDate today = BusinessTime.nowEat().toLocalDate();
        LocalDate dayAfterTomorrow = today.plusDays(2);
        String sql = """
                SELECT pa.username,
                       u.phone_number,
                       ps.expiry_date,
                       pp.price
                  FROM pppoe_subscriptions ps
                  JOIN pppoe_accounts pa ON ps.account_id = pa.id
                  LEFT JOIN pppoe_packages pp ON pp.id = ps.package_id
                  LEFT JOIN users u ON u.idxno = pa.customer_idxno
                 WHERE ps.status = 'ACTIVE'
                   AND ps.expiry_date > ?
                   AND ps.expiry_date <= ?
                   AND (CAST(? AS varchar) IS NULL OR pa.company_id = CAST(? AS varchar))
                 ORDER BY ps.expiry_date ASC
                 LIMIT 7
                """;
        return jdbcTemplate.query(sql, (rs, rowNum) -> {
            String rawPhone = rs.getString("phone_number");
            return OperationsCockpitResponse.RenewalDueItem.builder()
                    .accountUsername(rs.getString("username"))
                    .phoneMasked(maskPhone(rawPhone))
                    .expiryDate(rs.getDate("expiry_date").toLocalDate())
                    .amount(rs.getBigDecimal("price"))
                    .build();
        }, today, dayAfterTomorrow, effectiveScope, effectiveScope);
    }

    private List<OperationsCockpitResponse.RouterTrafficItem> fetchRouterTraffic(String effectiveScope) {
        LocalDateTime todayFrom = BusinessTime.nowEat().toLocalDate().atStartOfDay();
        String sql = """
                SELECT nd.name,
                       COUNT(CASE WHEN r.acctstoptime IS NULL THEN 1 END) AS active_sessions,
                       SUM(%s) AS total_bytes
                  FROM radacct r
                  JOIN network_device nd ON split_part(CAST(r.nasipaddress AS varchar), '/', 1) = nd.vpn_ip
                 WHERE r.acctstarttime >= ?
                   AND nd.vpn_ip IS NOT NULL
                   AND (CAST(? AS varchar) IS NULL OR nd.company_id = CAST(? AS varchar))
                 GROUP BY nd.name
                """.formatted(RadacctByteMath.GRAND_TOTAL_PG);
        List<OperationsCockpitResponse.RouterTrafficItem> items = jdbcTemplate.query(sql, (rs, rowNum) -> {
            long bytes = rs.getLong("total_bytes");
            double gb = bytes / (double) BYTES_PER_GB;
            return OperationsCockpitResponse.RouterTrafficItem.builder()
                    .routerName(rs.getString("name"))
                    .activeSessions(rs.getLong("active_sessions"))
                    .dataTransferredGb(Math.round(gb * 10) / 10.0)
                    .trafficSharePercent(0.0)
                    .build();
        }, todayFrom, effectiveScope, effectiveScope);

        double totalGb = items.stream().mapToDouble(OperationsCockpitResponse.RouterTrafficItem::getDataTransferredGb).sum();
        if (totalGb > 0) {
            items = items.stream()
                    .peek(item -> item.setTrafficSharePercent(Math.round((item.getDataTransferredGb() / totalGb) * 1000) / 10.0))
                    .sorted(Comparator.comparingLong(OperationsCockpitResponse.RouterTrafficItem::getActiveSessions).reversed())
                    .limit(5)
                    .toList();
        } else {
            items = items.stream()
                    .sorted(Comparator.comparingLong(OperationsCockpitResponse.RouterTrafficItem::getActiveSessions).reversed())
                    .limit(5)
                    .toList();
        }
        return items;
    }

    private OperationsCockpitResponse.HeatmapSummary buildHeatmap(String effectiveScope) {
        LocalDateTime from = BusinessTime.nowEat().toLocalDate().minusDays(6).atStartOfDay();
        LocalDateTime to = BusinessTime.nowEat().toLocalDate().plusDays(1).atStartOfDay();

        String sql = """
                SELECT EXTRACT(DOW FROM acctstarttime AT TIME ZONE 'Africa/Nairobi')::int AS day_of_week,
                       EXTRACT(HOUR FROM acctstarttime AT TIME ZONE 'Africa/Nairobi')::int AS hour_of_day,
                       SUM(%s) AS total_bytes
                  FROM radacct
                 WHERE acctstarttime >= ?
                   AND acctstarttime < ?
                   AND split_part(CAST(nasipaddress AS varchar), '/', 1) IN (
                       SELECT nd.vpn_ip
                         FROM network_device nd
                        WHERE nd.vpn_ip IS NOT NULL
                          AND (CAST(? AS varchar) IS NULL OR nd.company_id = CAST(? AS varchar))
                   )
                 GROUP BY day_of_week, hour_of_day
                """.formatted(RadacctByteMath.GRAND_TOTAL_PG);

        List<long[]> rawRows = jdbcTemplate.query(sql, (rs, rowNum) -> new long[]{
                rs.getLong("day_of_week"),
                rs.getLong("hour_of_day"),
                rs.getLong("total_bytes")
        }, from, to, effectiveScope, effectiveScope);

        double[][] grid = new double[7][24];
        double maxGb = 0.0;
        double totalGb = 0.0;
        double weekdayTotal = 0.0;
        double weekendTotal = 0.0;
        int weekdayCount = 0;
        int weekendCount = 0;

        for (long[] row : rawRows) {
            int dow = (int) row[0];
            int hour = (int) row[1];
            long bytes = row[2];
            double gb = bytes / (double) BYTES_PER_GB;
            grid[dow][hour] = gb;
            if (gb > maxGb) maxGb = gb;
            totalGb += gb;
            if (dow >= 1 && dow <= 5) {
                weekdayTotal += gb;
                weekdayCount++;
            } else {
                weekendTotal += gb;
                weekendCount++;
            }
        }

        List<OperationsCockpitResponse.HeatmapCell> cells = new ArrayList<>();
        int peakHourVal = -1;
        int peakHourDOW = -1;
        double peakGb = -1.0;
        int quietestHourVal = -1;
        int quietestHourDOW = -1;
        double quietestGb = Double.MAX_VALUE;

        for (int d = 0; d < 7; d++) {
            for (int h = 0; h < 24; h++) {
                double gb = grid[d][h];
                int intensity = 0;
                if (gb > 0 && maxGb > 0) {
                    intensity = (int) Math.min(4, Math.ceil(gb / maxGb * 4));
                }
                cells.add(OperationsCockpitResponse.HeatmapCell.builder()
                        .dayOfWeek(d)
                        .hourOfDay(h)
                        .volumeGb(Math.round(gb * 10) / 10.0)
                        .intensity(intensity)
                        .build());
                if (gb > peakGb) {
                    peakGb = gb;
                    peakHourDOW = d;
                    peakHourVal = h;
                }
                if (gb < quietestGb) {
                    quietestGb = gb;
                    quietestHourDOW = d;
                    quietestHourVal = h;
                }
            }
        }

        String peakHourStr = peakHourVal >= 0 ? String.format("%02d:00", peakHourVal) : "N/A";
        String quietestHourStr = quietestHourVal >= 0 ? String.format("%02d:00", quietestHourVal) : "N/A";

        double weekdayAvg = weekdayCount > 0 ? weekdayTotal / weekdayCount : 0.0;
        double weekendAvg = weekendCount > 0 ? weekendTotal / weekendCount : 0.0;

        return OperationsCockpitResponse.HeatmapSummary.builder()
                .peakHour(peakHourStr)
                .quietestHour(quietestHourStr)
                .weekdayAvgGb(String.format("%.1f GB", Math.round(weekdayAvg * 10) / 10.0))
                .weekendAvgGb(String.format("%.1f GB", Math.round(weekendAvg * 10) / 10.0))
                .cells(cells)
                .build();
    }

    private OperationsCockpitResponse.LivePaymentTicker buildLiveTicker(String effectiveScope) {
        LocalDateTime todayFrom = BusinessTime.nowEat().toLocalDate().atStartOfDay();
        LocalDateTime todayTo = todayFrom.plusDays(1);

        String sql = RECEIVED_PAYMENTS_SQL.formatted(1);

        List<OperationsCockpitResponse.TodayRecentPayment> payments;
        try {
            payments = jdbcTemplate.query(sql, (rs, rowNum) -> {
                UUID id = rs.getObject("id", java.util.UUID.class);
                double amount = rs.getDouble("amount");
                String account = rs.getString("account");
                LocalDateTime time = rs.getTimestamp("pay_time").toLocalDateTime();
                return new OperationsCockpitResponse.TodayRecentPayment(
                        id != null ? id.toString() : "",
                        amount,
                        account,
                        formatTimeAgo(time)
                );
            }, todayFrom, todayTo, effectiveScope, effectiveScope, todayFrom, todayTo, effectiveScope, effectiveScope);
        } catch (Exception ex) {
            log.error("OperationsCockpit: failed to fetch latest payment for live ticker (scope={})", effectiveScope, ex);
            payments = new ArrayList<>();
        }

        NetworkHealth health;
        try {
            health = countNetworkHealth(effectiveScope);
        } catch (Exception ex) {
            log.error("OperationsCockpit: failed to compute network health (scope={})", effectiveScope, ex);
            health = new NetworkHealth(0, 0);
        }

        OperationsCockpitResponse.LivePaymentTicker ticker;
        if (payments.isEmpty()) {
            ticker = OperationsCockpitResponse.LivePaymentTicker.builder()
                    .amount(0.0)
                    .account("")
                    .timeAgo("")
                    .healthyRouters(health.healthy)
                    .totalRouters(health.total)
                    .build();
        } else {
            OperationsCockpitResponse.TodayRecentPayment latest = payments.get(0);
            ticker = OperationsCockpitResponse.LivePaymentTicker.builder()
                    .amount(latest.getAmount())
                    .account(latest.getAccount())
                    .timeAgo(latest.getTimeAgo())
                    .healthyRouters(health.healthy)
                    .totalRouters(health.total)
                    .build();
        }
        return ticker;
    }

    private List<OperationsCockpitResponse.WhatsNextItem> buildWhatsNextQueue(String effectiveScope, long expiriesDue24hCount) {
        List<OperationsCockpitResponse.WhatsNextItem> items = new ArrayList<>();

        if (expiriesDue24hCount > 0) {
            items.add(OperationsCockpitResponse.WhatsNextItem.builder()
                    .id("EXPIRY-1")
                    .type("EXPIRY")
                    .title("Subscriptions expiring within 24h")
                    .description(expiriesDue24hCount + " subscription(s) require renewal attention")
                    .isUrgent(true)
                    .actionUrl("/api/v1/pppoe/subscriptions/expiring")
                    .build());
        }

        SmsResult smsResult = fetchSmsCredits();
        if (smsResult.low) {
            items.add(OperationsCockpitResponse.WhatsNextItem.builder()
                    .id("SMS-1")
                    .type("SMS_CREDIT")
                    .title("SMS balance low")
                    .description("Africa's Talking SMS credits are running low")
                    .isUrgent(true)
                    .actionUrl("/api/v1/settings/notifications")
                    .build());
        }

        LocalDateTime now = BusinessTime.nowEat();
        // Money received but work unfinished, or an STK outcome still unknown after the
        // prompt must have expired. In-flight states (INITIATING, PENDING_USER_PIN) and
        // settled/failed ones are not "unreconciled". 7-day window so yesterday's problems
        // do not disappear at midnight.
        String sql = """
                SELECT COUNT(*)
                  FROM trigger_payments tp
                 WHERE tp.datecreated >= ?
                   AND (tp.status IN ('PAID_GL_PENDING', 'PAID_PROVISIONING_FAILED', 'PAID_TV_MAC_MISSING')
                        OR (tp.status = 'INITIATION_UNKNOWN' AND tp.datecreated < ?))
                   AND (CAST(? AS varchar) IS NULL OR tp.company_id = CAST(? AS varchar))
                """;
        Integer unreconciled = jdbcTemplate.queryForObject(sql, Integer.class, now.minusDays(7), now.minusMinutes(15),
                effectiveScope, effectiveScope);
        if (unreconciled != null && unreconciled > 0) {
            items.add(OperationsCockpitResponse.WhatsNextItem.builder()
                    .id("UNRECONCILED-1")
                    .type("UNRECONCILED_PAYMENT")
                    .title("Unreconciled payments")
                    .description(unreconciled + " payment(s) paid but not finished, or with an unknown STK outcome (last 7 days)")
                    .isUrgent(false)
                    .actionUrl("/api/v1/payments/unreconciled")
                    .build());
        }

        return items;
    }

    private PaymentResult fetchTodayPayments(String effectiveScope, LocalDateTime todayFrom) {
        LocalDateTime todayTo = todayFrom.plusDays(1);
        String sql = RECEIVED_PAYMENTS_SQL.formatted(7);

        List<OperationsCockpitResponse.TodayRecentPayment> recent = jdbcTemplate.query(sql, (rs, rowNum) -> {
            UUID id = rs.getObject("id", java.util.UUID.class);
            double amount = rs.getDouble("amount");
            String account = rs.getString("account");
            LocalDateTime time = rs.getTimestamp("pay_time").toLocalDateTime();
            return new OperationsCockpitResponse.TodayRecentPayment(
                    id != null ? id.toString() : "",
                    amount,
                    account,
                    formatTimeAgo(time)
            );
        }, todayFrom, todayTo, effectiveScope, effectiveScope, todayFrom, todayTo, effectiveScope, effectiveScope);

        String countSql = """
                SELECT COUNT(*)
                  FROM pppoe_payments pp
                  JOIN pppoe_accounts pa ON pp.account_id = pa.id
                 WHERE pp.status = 'COMPLETED'
                   AND pp.created_at >= ? AND pp.created_at < ?
                   AND (CAST(? AS varchar) IS NULL OR pa.company_id = CAST(? AS varchar))
                """;
        Integer pppoeCount = jdbcTemplate.queryForObject(countSql, Integer.class, todayFrom, todayTo, effectiveScope, effectiveScope);
        String countSqlTrigger = """
                SELECT COUNT(*)
                  FROM trigger_payments tp
                 WHERE (tp.status = 'COMPLETED' OR tp.status LIKE 'PAID%')
                   AND tp.datecreated >= ? AND tp.datecreated < ?
                   AND (CAST(? AS varchar) IS NULL OR tp.company_id = CAST(? AS varchar))
                """;
        Integer triggerCount = jdbcTemplate.queryForObject(countSqlTrigger, Integer.class, todayFrom, todayTo, effectiveScope, effectiveScope);
        long total = (pppoeCount != null ? pppoeCount : 0) + (triggerCount != null ? triggerCount : 0);

        return new PaymentResult(total, recent);
    }

    private SmsResult fetchSmsCredits() {
        NotificationProvider provider = notificationProviderRepository
                .findFirstByChannelAndProviderNameAndIsActive(AFRICASTALKING_CHANNEL, AFRICASTALKING_PROVIDER, true)
                .orElse(null);

        if (provider == null || provider.getApiSecret() == null) {
            return new SmsResult(null, false);
        }

        try {
            String username = provider.getApiKey();
            String apiKey = encryptionUtil.decrypt(provider.getApiSecret());

            HttpHeaders headers = new HttpHeaders();
            headers.set("apiKey", apiKey);

            String url = "https://api.africastalking.com/version1/application?username="
                    + URLEncoder.encode(username, StandardCharsets.UTF_8);

            ResponseEntity<String> response = restTemplate.exchange(
                    url,
                    HttpMethod.GET,
                    new org.springframework.http.HttpEntity<>(headers),
                    String.class
            );

            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                return new SmsResult(null, false);
            }

            Integer balance = parseBalance(response.getBody());
            if (balance == null) {
                return new SmsResult(null, false);
            }

            int threshold = systemSettingRepository.findById(BALANCE_LOW_THRESHOLD_KEY)
                    .map(SystemSetting::getValue)
                    .filter(v -> v != null && !v.isBlank())
                    .map(Integer::parseInt)
                    .orElse(DEFAULT_BALANCE_THRESHOLD);

            return new SmsResult(balance, balance < threshold);
        } catch (Exception ex) {
            return new SmsResult(null, false);
        }
    }

    private Integer parseBalance(String body) {
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            Map<?, ?> root = mapper.readValue(body, Map.class);
            Object balance = extractBalanceFromMap(root);
            if (balance instanceof Number n) {
                return n.intValue();
            }
            if (balance instanceof String s) {
                return Integer.parseInt(s.trim());
            }
        } catch (Exception ignored) {
        }
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"balance\"\\s*:\\s*\"?([0-9.]+)\"?")
                    .matcher(body);
            if (m.find()) {
                String val = m.group(1).replaceAll("[^0-9]", "");
                if (!val.isBlank()) {
                    return Integer.parseInt(val);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private Object extractBalanceFromMap(Map<?, ?> map) {
        for (Object key : map.keySet()) {
            if (key != null && "balance".equalsIgnoreCase(key.toString())) {
                return map.get(key);
            }
            Object val = map.get(key);
            if (val instanceof Map) {
                Object nested = extractBalanceFromMap((Map<?, ?>) val);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private NetworkHealth countNetworkHealth(String effectiveScope) {
        String sql = """
                WITH ranked_match AS (
                    SELECT nd.id AS device_id, nr.idxno AS router_id, 1 AS rank
                      FROM network_device nd
                      JOIN network_routers nr ON nd.name = nr.name
                     UNION ALL
                    SELECT nd.id AS device_id, nr.idxno AS router_id, 2 AS rank
                      FROM network_device nd
                      JOIN network_routers nr
                        ON nr.management_ip IS NOT NULL
                       AND nd.ip_address IS NOT NULL
                       AND nr.management_ip ~ '^[0-9.]+$'
                       AND nd.ip_address ~ '^[0-9.]+$'
                       AND CAST(nr.management_ip AS inet) = CAST(nd.ip_address AS inet)
                ),
                best_match AS (
                    SELECT DISTINCT ON (device_id) device_id, router_id, rank
                      FROM ranked_match
                     ORDER BY device_id, rank ASC
                ),
                combined AS (
                    SELECT nd.id AS device_id,
                           nr.idxno AS router_id,
                           COALESCE(nd.name, nr.name) AS name,
                           nd.online AS device_online,
                           nr.node_status AS router_node_status,
                           COALESCE(nd.vpn_ip, nr.vpn_ip, nr.management_ip, nd.ip_address, nr.ip_address) AS nas_match_ip,
                           COALESCE(nd.company_id, nr.company_id) AS company_code
                      FROM network_device nd
                      LEFT JOIN best_match bm ON bm.device_id = nd.id
                      LEFT JOIN network_routers nr ON nr.idxno = bm.router_id
                     WHERE (nd.vpn_ip IS NOT NULL OR nr.idxno IS NOT NULL)
                     UNION ALL
                    SELECT NULL AS device_id,
                           nr.idxno AS router_id,
                           nr.name AS name,
                           NULL AS device_online,
                           nr.node_status AS router_node_status,
                           COALESCE(nr.vpn_ip, nr.management_ip, nr.ip_address) AS nas_match_ip,
                           nr.company_id AS company_code
                      FROM network_routers nr
                     WHERE NOT EXISTS (SELECT 1 FROM best_match bm WHERE bm.router_id = nr.idxno)
                       AND (nr.vpn_ip IS NOT NULL OR nr.management_ip IS NOT NULL OR nr.ip_address IS NOT NULL)
                ),
                radacct_online AS (
                    SELECT DISTINCT split_part(CAST(nasipaddress AS varchar), '/', 1) AS nas_ip
                      FROM radacct
                     WHERE acctstoptime IS NULL
                ),
                scope_filtered AS (
                    SELECT c.device_online,
                           c.router_node_status,
                           CASE
                               WHEN ro.nas_ip IS NOT NULL THEN TRUE
                               ELSE FALSE
                           END AS has_live_sessions
                      FROM combined c
                      LEFT JOIN radacct_online ro ON ro.nas_ip = c.nas_match_ip
                      LEFT JOIN companies co
                        ON co.code = c.company_code
                        OR CAST(co.id AS varchar) = c.company_code
                     WHERE (CAST(? AS varchar) IS NULL
                           OR c.company_code = CAST(? AS varchar)
                           OR co.code = CAST(? AS varchar)
                           OR CAST(co.id AS varchar) = CAST(? AS varchar))
                )
                SELECT COUNT(*) AS total,
                       COUNT(CASE WHEN
                           device_online = TRUE
                           OR UPPER(COALESCE(router_node_status, '')) IN ('ONLINE', 'UP', 'ACTIVE')
                           OR has_live_sessions = TRUE
                       THEN 1 END) AS healthy
                  FROM scope_filtered
                """;
        Map<String, Object> row = jdbcTemplate.queryForMap(sql,
                effectiveScope, effectiveScope, effectiveScope, effectiveScope);
        int total = ((Number) row.getOrDefault("total", 0)).intValue();
        int healthy = ((Number) row.getOrDefault("healthy", 0)).intValue();
        if (log.isDebugEnabled()) {
            log.debug("OperationsCockpit: network health total={}, healthy={}, scope={}",
                    total, healthy, effectiveScope);
        }
        return new NetworkHealth(total, healthy);
    }

    private String formatTimeAgo(LocalDateTime time) {
        if (time == null) return "unknown";
        Duration duration = Duration.between(time, BusinessTime.nowEat());
        long minutes = duration.toMinutes();
        if (minutes < 1) return "just now";
        if (minutes < 60) return minutes + " minutes ago";
        long hours = minutes / 60;
        if (hours < 24) return hours + " hours ago";
        long days = hours / 24;
        return days + " days ago";
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) return "";
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.length() <= 6) return digits;
        int maskLen = digits.length() - 6;
        StringBuilder sb = new StringBuilder(digits);
        for (int i = 3; i < 3 + maskLen; i++) {
            sb.setCharAt(i, '*');
        }
        return sb.toString();
    }

    private record NetworkHealth(int total, int healthy) {
    }

    private record PaymentResult(long count, List<OperationsCockpitResponse.TodayRecentPayment> recent) {
    }

    private record SmsResult(Integer count, boolean low) {
    }
}
