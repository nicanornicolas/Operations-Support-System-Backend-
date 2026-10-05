package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * Entry point for every mobile-money callback (tenancy R2, blueprint 5.2).
 * <p>
 * A callback arrives with no signed-in user and so no company. Before any settlement work
 * starts, the payment it refers to is looked up (a short platform-scope read) and the
 * settlement then runs bound to that payment's company: the ledger posting, the session
 * and the provisioning all happen under the right company. The company always comes from
 * the stored payment, never from the callback body.
 * </p>
 * A callback that matches no payment is still recorded (orphan evidence) under platform
 * scope; it belongs to no company yet.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentCallbackGateway {

    private static final String ACTOR = "payment-callback";

    private final UnifiedPaymentCallbackService callbackService;
    private final PaymentService pppoePaymentService;
    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    /** Hotspot, TV and PPPoE callbacks on the unified endpoints. */
    public void process(MpesaCallbackDto callback) {
        runForOwner(callback, () -> callbackService.processCallback(callback));
    }

    /** The PPPoE-only callback endpoint. */
    public void processPppoe(MpesaCallbackDto callback) {
        runForOwner(callback, () -> pppoePaymentService.handleCallback(callback));
    }

    private void runForOwner(MpesaCallbackDto callback, Runnable settlement) {
        UUID tenantId = ownerOf(checkoutRequestId(callback));
        if (tenantId != null) {
            tenantRunner.runForTenant(tenantId, ACTOR, settlement);
        } else {
            // unknown payment, or a payment with no company: nothing to bind to
            tenantRunner.callAsPlatform(ACTOR, () -> {
                settlement.run();
                return null;
            });
        }
    }

    /**
     * Company of the payment this callback settles, or null.
     * <p>
     * Plain JDBC on purpose. In a web request the persistence session keeps the first
     * connection it takes until the request ends, together with the company that was bound
     * when it was taken. Looking the payment up through a repository here would pin the
     * whole request to platform scope; this query uses its own connection and gives it
     * straight back, so the settlement's connection is first taken under the company.
     * </p>
     */
    private UUID ownerOf(String checkoutRequestId) {
        if (checkoutRequestId == null || checkoutRequestId.isBlank()) {
            return null;
        }
        return tenantRunner.callAsPlatform(ACTOR + ":ingest", () -> {
            List<UUID> hotspot = jdbcTemplate.query(
                    "SELECT tenant_id FROM trigger_payments WHERE checkout_request_id = ? OR transaction_reference = ? LIMIT 1",
                    (rs, row) -> rs.getObject(1, UUID.class), checkoutRequestId, checkoutRequestId);
            List<UUID> found = !hotspot.isEmpty() ? hotspot : jdbcTemplate.query(
                    "SELECT tenant_id FROM pppoe_payments WHERE checkout_request_id = ? LIMIT 1",
                    (rs, row) -> rs.getObject(1, UUID.class), checkoutRequestId);
            if (!found.isEmpty() && found.get(0) == null) {
                log.error("PAYMENT_CALLBACK_NO_COMPANY checkoutRequestId={}: the payment has no company", checkoutRequestId);
            }
            return found.isEmpty() ? null : found.get(0);
        });
    }

    private static String checkoutRequestId(MpesaCallbackDto callback) {
        if (callback == null || callback.getBody() == null || callback.getBody().getStkCallback() == null) {
            return null;   // the settlement code answers the malformed payload itself
        }
        return callback.getBody().getStkCallback().getCheckoutRequestID();
    }
}
