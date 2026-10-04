package com.ikonex.ibs_api.bulkalerts.ibs;

import com.ikonex.ibs_api.bulkalerts.core.domain.TriggerSource;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertRepository;
import com.ikonex.ibs_api.bulkalerts.core.service.AlertDispatcher;
import com.ikonex.ibs_api.bulkalerts.core.service.WatermarkService;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

/**
 * SUBSCRIPTION_EXPIRING and SUBSCRIPTION_EXPIRED for PPPoE subscriptions.
 * Runs once a day after {@code bulkalerts.ibs.expiry-scan-time} (default 09:00).
 * If the app was down at that time it catches up when it starts, but never
 * before the configured time (no 6am SMS), and never twice for the same day.
 * One reminder is sent per configured daysBefore (e.g. 3 days and 1 day before).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IbsExpiryScanner {

    private static final String MARKER = "IBS_EXPIRY_SCAN";

    static final String SUBSCRIPTIONS_EXPIRING_ON = """
            SELECT s.id, s.customer_idxno, s.customer_id, s.expiry_date, pk.name AS package_name, pk.price
              FROM pppoe_subscriptions s
              LEFT JOIN pppoe_packages pk ON pk.id = s.package_id
             WHERE s.expiry_date = ? AND s.status IN (%s)
             ORDER BY s.id
            """;

    private final JdbcTemplate jdbc;
    private final IbsCustomerDirectory directory;
    private final AlertDispatcher dispatcher;
    private final BulkAlertRepository alerts;
    private final WatermarkService watermarks;

    @Value("${bulkalerts.ibs.expiry-scan-time:09:00}")
    private LocalTime scanTime;

    @Value("${bulkalerts.ibs.watchers.enabled:true}")
    private boolean enabled;

    @Scheduled(fixedDelayString = "${bulkalerts.ibs.expiry-scan-check-ms:300000}",
            initialDelayString = "${bulkalerts.ibs.expiry-scan-initial-delay-ms:90000}")
    public void runIfDue() {
        if (!enabled || LocalTime.now().isBefore(scanTime)) {
            return;
        }
        LocalDate today = LocalDate.now();
        if (watermarks.lastId(MARKER).filter(today.toString()::equals).isPresent()) {
            return; // already ran today
        }
        try {
            scan(today);
        } finally {
            watermarks.advance(MARKER, LocalDateTime.now(), today.toString());
        }
    }

    void scan(LocalDate today) {
        for (Integer daysBefore : alerts.findActiveDaysBefore("SUBSCRIPTION_EXPIRING")) {
            LocalDate expiry = today.plusDays(daysBefore);
            int count = forEachSubscription(expiry, "'ACTIVE'",
                    rs -> dispatch(rs, "SUBSCRIPTION_EXPIRING", daysBefore));
            log.info("[BulkAlerts] Expiry scan: {} subscription(s) expire in {} day(s) ({}).", count, daysBefore, expiry);
        }
        int expired = forEachSubscription(today, "'ACTIVE','EXPIRED'", rs -> dispatch(rs, "SUBSCRIPTION_EXPIRED", null));
        log.info("[BulkAlerts] Expiry scan: {} subscription(s) expire today ({}).", expired, today);
    }

    @FunctionalInterface
    interface RowHandler {
        void handle(ResultSet rs) throws SQLException;
    }

    private int forEachSubscription(LocalDate expiry, String statuses, RowHandler handler) {
        int[] count = {0};
        try {
            jdbc.query(SUBSCRIPTIONS_EXPIRING_ON.formatted(statuses), (RowCallbackHandler) rs -> {
                count[0]++;
                try {
                    handler.handle(rs);
                } catch (Exception e) {
                    log.error("[BulkAlerts] Expiry alert failed for subscription {}", rs.getString("id"), e);
                }
            }, Date.valueOf(expiry));
        } catch (Exception e) {
            log.error("[BulkAlerts] Expiry scan query failed for {}", expiry, e);
        }
        return count[0];
    }

    private void dispatch(ResultSet rs, String type, Integer daysBefore) throws SQLException {
        String subscriptionId = rs.getString("id");
        LocalDate expiry = rs.getDate("expiry_date").toLocalDate();
        var contact = directory.customer((Long) rs.getObject("customer_idxno"), (UUID) rs.getObject("customer_id"));
        if (contact.isEmpty()) {
            log.warn("[BulkAlerts] {} skipped for subscription {}: customer not found.", type, subscriptionId);
            return;
        }
        var c = contact.get();
        String key = daysBefore == null
                ? type + ":subscription:" + subscriptionId + ":" + expiry
                : type + ":subscription:" + subscriptionId + ":" + expiry + ":" + daysBefore;

        dispatcher.dispatch(AlertEvent.builder(type)
                .tenant(c.companyId())
                .recipient("CUSTOMER", c.toRecipient())
                .daysBefore(daysBefore)
                .variable("customerName", c.name())
                .variable("accountNumber", c.accountNumber())
                .variable("packageName", rs.getString("package_name"))
                .variable("expiryDate", IbsFormat.date(expiry))
                .variable("daysLeft", daysBefore)
                .variable("amount", IbsFormat.amount(rs.getBigDecimal("price")))
                .reference("PPPOE_SUBSCRIPTION", subscriptionId)
                .idempotencyKey(key)
                .source(TriggerSource.SCHEDULER)
                .build());
    }
}
