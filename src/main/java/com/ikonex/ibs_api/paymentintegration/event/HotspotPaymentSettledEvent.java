package com.ikonex.ibs_api.paymentintegration.event;

import java.util.UUID;

public record HotspotPaymentSettledEvent(UUID paymentId) {
}
