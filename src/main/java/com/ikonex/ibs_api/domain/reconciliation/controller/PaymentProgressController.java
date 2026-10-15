package com.ikonex.ibs_api.domain.reconciliation.controller;

import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentIntent;
import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentIntentStatus;
import com.ikonex.ibs_api.domain.reconciliation.repository.PaymentIntentRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@PublicEndpoint("GET /api/v1/payment-intents/{id}/progress — the payer polls its own payment")
@RestController
@RequestMapping("/api/v1/payment-intents")
@RequiredArgsConstructor
@Tag(name = "Payment Progress Poller", description = "Atomic state-progressive checkout polling for captive portals")
public class PaymentProgressController {

    private final PaymentIntentRepository intentRepository;
    private final ServiceEntitlementRepository entitlementRepository;
    private final JdbcTemplate jdbcTemplate;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAccess companyAccess;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentProgressResponse {
        private String paymentStatus;
        private String entitlementStatus;
        private String sessionStatus;
        private String connectionState;
        private String mpesaReceipt;
        private Long secondsRemaining;
    }

    @GetMapping("/{id}/progress")
    @Operation(summary = "Evaluate live progress of payment settlement and RADIUS/MikroTik session state")
    public ResponseEntity<ApiResponse<PaymentProgressResponse>> getProgress(@PathVariable UUID id) {
        PaymentIntent intent = intentRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Payment intent not found: " + id));

        // an intent of another company is "not found", like one that does not exist
        companyAccess.requireTenantOrNotFound(intent.getCompanyId(), "Payment intent not found: " + id);
        PaymentIntentStatus intentStatus = intent.getStatus();
        String paymentStatus = mapPaymentStatus(intentStatus);
        String entitlementStatus = "PENDING_PAYMENT";
        String sessionStatus = "UNKNOWN";
        String connectionState = "PENDING";

        if (intentStatus == PaymentIntentStatus.SUCCESS) {
            var entOpt = entitlementRepository.findByServiceOrderId(intent.getServiceOrder().getId());
            if (entOpt.isPresent()) {
                ServiceEntitlement ent = entOpt.get();
                entitlementStatus = ent.getStatus().name();

                // Check active RADIUS session - try both hotspot and PPPoE username formats
                String username = null;
                if (ent.getServiceType() != null) {
                    if (ent.getServiceType().name().equals("PPPOE")) {
                        username = "pppoe_" + ent.getCustomerId();
                    } else {
                        username = "hs_" + ent.getCustomerId();
                    }
                }

                if (username != null) {
                    String sql = "SELECT COUNT(*) FROM radacct WHERE username = ? AND acctstoptime IS NULL";
                    Integer activeCount = 0;
                    try {
                        activeCount = jdbcTemplate.queryForObject(sql, Integer.class, username);
                    } catch (Exception ignored) {}

                    if (activeCount != null && activeCount > 0) {
                        sessionStatus = "ACTIVE";
                        connectionState = "FULLY_CONNECTED";
                    } else {
                        sessionStatus = "AUTHENTICATING";
                        connectionState = "AUTHORIZED";
                    }
                }
            }
        } else if (intentStatus == PaymentIntentStatus.FAILED) {
            connectionState = "FAILED";
        }

        return ResponseFactory.success("Progress evaluated", PaymentProgressResponse.builder()
                .paymentStatus(paymentStatus)
                .entitlementStatus(entitlementStatus)
                .sessionStatus(sessionStatus)
                .connectionState(connectionState)
                .build());
    }

    private String mapPaymentStatus(PaymentIntentStatus status) {
        return switch (status) {
            case SUCCESS -> "RECONCILED";
            case FAILED -> "FAILED";
            case EXPIRED -> "EXPIRED";
            default -> "PENDING";
        };
    }
}
