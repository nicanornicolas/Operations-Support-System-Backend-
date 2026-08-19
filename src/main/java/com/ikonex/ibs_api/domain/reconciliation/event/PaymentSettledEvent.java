package com.ikonex.ibs_api.domain.reconciliation.event;

import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import lombok.Builder;
import lombok.Getter;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Builder
public class PaymentSettledEvent {
    private final UUID serviceOrderId;
    private final String orderNumber;
    private final UUID paymentIntentId;
    private final UUID paymentGatewayEventId;
    private final Long customerId;
    private final Long packageId;
    private final UUID pppoePackageId;
    private final ServiceType serviceType;
    private final BigDecimal amount;
    private final String mpesaReceiptNumber;
    private final UUID companyId;
    private final Long stationId;
    private final Long routerId;
    private final LocalDateTime settledAt;
    private final String macAddress;
    private final String ipAddress;
}
