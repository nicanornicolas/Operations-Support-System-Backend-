package com.ikonex.ibs_api.finance.refund.dto;

import com.ikonex.ibs_api.finance.refund.entity.Refund;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public record RefundView(UUID id, String paymentType, UUID paymentId, String serviceType, Long routerId,
                         UUID customerId, BigDecimal amount, String reason, String status, String companyId,
                         String requestedBy, String processedBy, LocalDateTime createdAt, LocalDateTime processedAt) {

    public static RefundView of(Refund r) {
        return new RefundView(r.getId(), r.getPaymentType(), r.getPaymentId(), r.getServiceType(), r.getRouterId(),
                r.getCustomerId(), r.getAmount(), r.getReason(), r.getStatus().name(), r.getCompanyId(),
                r.getRequestedBy(), r.getProcessedBy(), r.getCreatedAt(), r.getProcessedAt());
    }
}
