package com.ikonex.ibs_api.bulkalerts.ibs;

import com.ikonex.ibs_api.bulkalerts.core.config.AlertTaskRunner;
import com.ikonex.ibs_api.bulkalerts.core.domain.TriggerSource;
import com.ikonex.ibs_api.bulkalerts.core.service.AlertDispatcher;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertEvent;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertRecipient;
import com.ikonex.ibs_api.paymentintegration.event.HotspotPaymentSettledEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * HOTSPOT_PURCHASE: sends the receipt SMS the moment a hotspot M-Pesa payment settles.
 * <p>
 * Listens to the {@link HotspotPaymentSettledEvent} that IBS already publishes,
 * so no payment code changes. Runs after the payment commits and on the module's
 * own thread, so an alert problem can never slow down or fail a payment.
 * <p>
 * The company comes from the session row itself (hotspot_session.company_id):
 * a purchase on company A's hotspot uses company A's template and SMS sender,
 * or the Ikonex defaults when company A has not configured its own.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HotspotPurchaseAlertListener {

    public static final String TYPE = "HOTSPOT_PURCHASE";

    /** IBS activates the session in its own post-commit step; wait briefly for the expiry to be set. */
    private static final int WAIT_ATTEMPTS = 8;
    private static final long WAIT_MS = 1_500;

    static final String SESSION_FOR_PAYMENT = """
            SELECT hs.id, hs.client_phone, hs.payer_phone, hs.voucher_code, hs.package_name,
                   COALESCE(hs.amount_paid, tp.amount) AS amount, hs.expires_at,
                   COALESCE(NULLIF(hs.mpesa_reference, ''), tp.mpesa_receipt) AS mpesa_reference,
                   COALESCE(NULLIF(hs.company_id, ''), NULLIF(tp.company_id, '')) AS company_id,
                   hs.session_status
              FROM trigger_payments tp
              JOIN hotspot_session hs ON hs.id = tp.session_id
             WHERE tp.id = ?
            """;

    private final JdbcTemplate jdbc;
    private final AlertDispatcher dispatcher;
    private final AlertTaskRunner runner;

    record PurchasedSession(long id, String clientPhone, String payerPhone, String voucherCode, String packageName,
                            BigDecimal amount, LocalDateTime expiresAt, String mpesaReference, String companyId,
                            String status) {
        boolean activated() {
            return "ACTIVE".equalsIgnoreCase(status) && expiresAt != null;
        }
    }

    @org.springframework.beans.factory.annotation.Value("${bulkalerts.ibs.watchers.enabled:true}")
    private boolean watchersEnabled;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onHotspotPaymentSettled(HotspotPaymentSettledEvent event) {
        // off with the rest of the module: until the bulk_alert_* tables exist every purchase would log a failure
        if (!watchersEnabled) {
            return;
        }
        UUID paymentId = event.paymentId();
        runner.run("hotspot purchase alert for payment " + paymentId, () -> handle(paymentId));
    }

    void handle(UUID paymentId) {
        Optional<PurchasedSession> session = awaitActivation(paymentId);
        if (session.isEmpty()) {
            log.warn("[BulkAlerts] No hotspot session found for settled payment {}; purchase alert not sent.", paymentId);
            return;
        }
        PurchasedSession s = session.get();
        if (!s.activated()) {
            log.info("[BulkAlerts] Session {} not yet active after waiting; sending purchase alert without expiry.", s.id());
        }

        AlertEvent alert = AlertEvent.builder(TYPE)
                .tenant(s.companyId())
                .recipient("CUSTOMER", AlertRecipient.phoneOnly(null, s.clientPhone()))
                .recipient("PAYER", AlertRecipient.phoneOnly(null, s.payerPhone()))
                .variable("customerPhone", s.clientPhone())
                .variable("voucherCode", s.voucherCode())
                .variable("packageName", s.packageName())
                .variable("amount", IbsFormat.amount(s.amount()))
                .variable("expiresAt", IbsFormat.dateTime(s.expiresAt()))
                .variable("mpesaReference", s.mpesaReference())
                .reference("HOTSPOT_SESSION", s.id())
                .idempotencyKey(TYPE + ":session:" + s.id())
                .source(TriggerSource.EVENT)
                .build();
        dispatcher.dispatch(alert);
    }

    private Optional<PurchasedSession> awaitActivation(UUID paymentId) {
        Optional<PurchasedSession> latest = Optional.empty();
        for (int attempt = 1; attempt <= WAIT_ATTEMPTS; attempt++) {
            latest = load(paymentId);
            if (latest.isEmpty() || latest.get().activated()) {
                return latest;
            }
            try {
                Thread.sleep(WAIT_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return latest;
            }
        }
        return latest;
    }

    private Optional<PurchasedSession> load(UUID paymentId) {
        List<PurchasedSession> rows = jdbc.query(SESSION_FOR_PAYMENT, (rs, i) -> {
            Timestamp expires = rs.getTimestamp("expires_at");
            return new PurchasedSession(rs.getLong("id"), rs.getString("client_phone"), rs.getString("payer_phone"),
                    rs.getString("voucher_code"), rs.getString("package_name"), rs.getBigDecimal("amount"),
                    expires == null ? null : expires.toLocalDateTime(), rs.getString("mpesa_reference"),
                    rs.getString("company_id"), rs.getString("session_status"));
        }, paymentId);
        return rows.stream().findFirst();
    }
}
