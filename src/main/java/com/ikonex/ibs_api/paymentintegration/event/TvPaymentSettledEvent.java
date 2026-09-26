package com.ikonex.ibs_api.paymentintegration.event;

import java.util.UUID;

/** Published inside the settlement transaction of a TV trigger_payments row; handled after commit. */
public record TvPaymentSettledEvent(UUID paymentId) {
}
