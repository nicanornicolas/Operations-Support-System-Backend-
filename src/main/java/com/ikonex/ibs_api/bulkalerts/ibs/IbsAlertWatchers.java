package com.ikonex.ibs_api.bulkalerts.ibs;

import com.ikonex.ibs_api.bulkalerts.core.domain.TriggerSource;
import com.ikonex.ibs_api.bulkalerts.core.service.AlertDispatcher;
import com.ikonex.ibs_api.bulkalerts.core.service.WatermarkService;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertEvent;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertRecipient;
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
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Detects IBS events that have no application event, by reading new rows from
 * the existing tables every minute (read-only). Each source keeps a watermark,
 * and every alert has an idempotency key, so a row alerts once even if it is
 * seen again. Each source is isolated: one failing never stops the others.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IbsAlertWatchers {

    private static final int BATCH = 200;

    static final String PPPOE_PAYMENTS = """
            SELECT p.id, COALESCE(p.updated_at, p.created_at) AS changed_at, p.amount, p.mpesa_receipt,
                   p.phone_number, p.customer_idxno, p.customer_id, s.expiry_date, pk.name AS package_name
              FROM pppoe_payments p
              LEFT JOIN pppoe_subscriptions s ON s.id = p.subscription_id
              LEFT JOIN pppoe_packages pk ON pk.id = s.package_id
             WHERE p.status = 'COMPLETED' AND COALESCE(p.updated_at, p.created_at) >= ?
             ORDER BY changed_at, p.id
             LIMIT ?
            """;

    /** Printed/batch vouchers only: M-Pesa purchases already get HOTSPOT_PURCHASE. */
    static final String REDEEMED_VOUCHERS = """
            SELECT hs.id, hs.redeemed_at::timestamp AS changed_at, hs.client_phone, hs.voucher_code,
                   hs.package_name, hs.expires_at, hs.company_id
              FROM hotspot_session hs
             WHERE hs.redeemed_at IS NOT NULL AND hs.voucher_batch_id IS NOT NULL
               AND hs.redeemed_at::timestamp >= ?
             ORDER BY changed_at, hs.id
             LIMIT ?
            """;

    static final String TICKETS_CREATED = """
            SELECT t.idxno, t.created_at AS changed_at, t.ticket_number, t.title, t.status, t.priority,
                   COALESCE(t.customer_id, t.creator_customer_id) AS customer_id, t.assigned_agent_id, t.company_id
              FROM tickets t
             WHERE t.created_at >= ?
             ORDER BY changed_at, t.idxno
             LIMIT ?
            """;

    /** Status changes only (not the initial OPEN, not edits that keep the status). */
    static final String TICKETS_UPDATED = """
            SELECT t.idxno, t.updated_at AS changed_at, t.ticket_number, t.title, t.status, t.priority,
                   COALESCE(t.customer_id, t.creator_customer_id) AS customer_id, t.assigned_agent_id, t.company_id
              FROM tickets t
             WHERE t.updated_at >= ? AND t.updated_at > t.created_at + INTERVAL '5 seconds'
               AND t.status <> 'OPEN'
             ORDER BY changed_at, t.idxno
             LIMIT ?
            """;

    static final String ROUTERS_OFFLINE = """
            SELECT d.id, d.last_checked_at AS changed_at, d.name, d.ip_address, d.location,
                   d.last_seen_at, d.company_id
              FROM network_device d
             WHERE d.active AND NOT d.online AND d.last_checked_at >= ?
             ORDER BY changed_at, d.id
             LIMIT ?
            """;

    private final JdbcTemplate jdbc;
    private final IbsCustomerDirectory directory;
    private final AlertDispatcher dispatcher;
    private final WatermarkService watermarks;

    @Value("${bulkalerts.ibs.watchers.enabled:true}")
    private boolean enabled;

    @Scheduled(fixedDelayString = "${bulkalerts.ibs.watchers.poll-interval-ms:60000}",
            initialDelayString = "${bulkalerts.ibs.watchers.initial-delay-ms:60000}")
    public void poll() {
        if (!enabled) {
            return;
        }
        watch("PPPOE_PAYMENT_RECEIVED", PPPOE_PAYMENTS, this::onPppoePayment);
        watch("VOUCHER_REDEEMED", REDEEMED_VOUCHERS, this::onVoucherRedeemed);
        watch("TICKET_CREATED", TICKETS_CREATED, rs -> onTicket(rs, "TICKET_CREATED"));
        watch("TICKET_UPDATED", TICKETS_UPDATED, rs -> onTicket(rs, "TICKET_UPDATED"));
        watch("ROUTER_OFFLINE", ROUTERS_OFFLINE, this::onRouterOffline);
    }

    @FunctionalInterface
    interface RowHandler {
        void handle(ResultSet rs) throws SQLException;
    }

    /** Reads rows changed since the watermark, handles each, then moves the watermark. */
    private void watch(String source, String sql, RowHandler handler) {
        try {
            LocalDateTime since = watermarks.current(source);
            LocalDateTime[] last = {null};
            String[] lastId = {null};
            jdbc.query(sql, (RowCallbackHandler) rs -> {
                try {
                    handler.handle(rs);
                } catch (Exception e) {
                    log.error("[BulkAlerts] {} watcher could not handle row {}", source, rs.getString(1), e);
                }
                last[0] = rs.getTimestamp("changed_at").toLocalDateTime();
                lastId[0] = rs.getString(1);
            }, Timestamp.valueOf(since), BATCH);
            if (last[0] != null) {
                watermarks.advance(source, last[0], lastId[0]);
            }
        } catch (Exception e) {
            log.error("[BulkAlerts] {} watcher failed this cycle; will retry next minute.", source, e);
        }
    }

    private void onPppoePayment(ResultSet rs) throws SQLException {
        String paymentId = rs.getString("id");
        Long customerIdxno = (Long) rs.getObject("customer_idxno");
        UUID customerUuid = (UUID) rs.getObject("customer_id");
        Optional<IbsCustomerDirectory.Contact> contact = directory.customer(customerIdxno, customerUuid);

        // The phone the customer paid from is the fallback when their profile has none.
        String paymentPhone = blankToNull(rs.getString("phone_number"));
        AlertRecipient customer = contact
                .map(c -> withFallbackPhone(c.toRecipient(), paymentPhone))
                .orElse(AlertRecipient.phoneOnly(null, paymentPhone));
        Date expiry = rs.getDate("expiry_date");

        dispatcher.dispatch(AlertEvent.builder("PPPOE_PAYMENT_RECEIVED")
                .tenant(contact.map(IbsCustomerDirectory.Contact::companyId).orElse(null))
                .recipient("CUSTOMER", customer)
                .variable("customerName", customer.name())
                .variable("customerPhone", customer.phone())
                .variable("accountNumber", contact.map(IbsCustomerDirectory.Contact::accountNumber).orElse(null))
                .variable("amount", IbsFormat.amount(rs.getBigDecimal("amount")))
                .variable("mpesaReceipt", rs.getString("mpesa_receipt"))
                .variable("packageName", rs.getString("package_name"))
                .variable("newExpiryDate", expiry == null ? null : IbsFormat.date(expiry.toLocalDate()))
                .reference("PPPOE_PAYMENT", paymentId)
                .idempotencyKey("PPPOE_PAYMENT_RECEIVED:payment:" + paymentId)
                .source(TriggerSource.WATCHER)
                .build());
    }

    private static AlertRecipient withFallbackPhone(AlertRecipient recipient, String fallbackPhone) {
        if (recipient.phone() != null || fallbackPhone == null) {
            return recipient;
        }
        return new AlertRecipient(recipient.name(), fallbackPhone, recipient.email(), recipient.userRef(), recipient.variables());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private void onVoucherRedeemed(ResultSet rs) throws SQLException {
        long sessionId = rs.getLong("id");
        Timestamp expires = rs.getTimestamp("expires_at");
        dispatcher.dispatch(AlertEvent.builder("VOUCHER_REDEEMED")
                .tenant(rs.getString("company_id"))
                .recipient("CUSTOMER", AlertRecipient.phoneOnly(null, rs.getString("client_phone")))
                .variable("customerPhone", rs.getString("client_phone"))
                .variable("voucherCode", rs.getString("voucher_code"))
                .variable("packageName", rs.getString("package_name"))
                .variable("expiresAt", expires == null ? null : IbsFormat.dateTime(expires.toLocalDateTime()))
                .reference("HOTSPOT_SESSION", sessionId)
                .idempotencyKey("VOUCHER_REDEEMED:session:" + sessionId)
                .source(TriggerSource.WATCHER)
                .build());
    }

    private void onTicket(ResultSet rs, String type) throws SQLException {
        long ticketId = rs.getLong("idxno");
        String status = rs.getString("status");
        Optional<IbsCustomerDirectory.Contact> customer = directory.byLegacyCustomerId((Long) rs.getObject("customer_id"));
        Optional<IbsCustomerDirectory.Contact> agent = directory.user((Long) rs.getObject("assigned_agent_id"));
        String company = Optional.ofNullable(rs.getString("company_id"))
                .or(() -> customer.map(IbsCustomerDirectory.Contact::companyId)).orElse(null);

        String key = "TICKET_UPDATED".equals(type)
                ? type + ":ticket:" + ticketId + ":" + status
                : type + ":ticket:" + ticketId;
        dispatcher.dispatch(AlertEvent.builder(type)
                .tenant(company)
                .recipient("CUSTOMER", customer.map(IbsCustomerDirectory.Contact::toRecipient).orElse(null))
                .recipient("ASSIGNED_AGENT", agent.map(IbsCustomerDirectory.Contact::toRecipient).orElse(null))
                .recipients("COMPANY_STAFF", directory.staffOf(company))
                .variable("customerName", customer.map(IbsCustomerDirectory.Contact::name).orElse(null))
                .variable("ticketNumber", rs.getString("ticket_number"))
                .variable("ticketTitle", rs.getString("title"))
                .variable("ticketStatus", status)
                .variable("priority", rs.getString("priority"))
                .reference("TICKET", ticketId)
                .idempotencyKey(key)
                .source(TriggerSource.WATCHER)
                .build());
    }

    private void onRouterOffline(ResultSet rs) throws SQLException {
        long deviceId = rs.getLong("id");
        Timestamp lastSeen = rs.getTimestamp("last_seen_at");
        String company = rs.getString("company_id");
        // One alert per outage: the outage is identified by when the router was last seen.
        String episode = lastSeen == null ? "never" : String.valueOf(lastSeen.getTime());
        dispatcher.dispatch(AlertEvent.builder("ROUTER_OFFLINE")
                .tenant(company)
                .recipients("COMPANY_STAFF", directory.staffOf(company))
                .variable("routerName", rs.getString("name"))
                .variable("routerIp", rs.getString("ip_address"))
                .variable("location", rs.getString("location"))
                .variable("lastSeenAt", lastSeen == null ? "never" : IbsFormat.dateTime(lastSeen.toLocalDateTime()))
                .reference("NETWORK_DEVICE", deviceId)
                .idempotencyKey("ROUTER_OFFLINE:device:" + deviceId + ":" + episode)
                .source(TriggerSource.WATCHER)
                .build());
    }
}
