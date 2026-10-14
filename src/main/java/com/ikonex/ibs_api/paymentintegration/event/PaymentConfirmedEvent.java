package com.ikonex.ibs_api.paymentintegration.event;

import java.math.BigDecimal;

/**
 * Money was received and recorded. Published inside the settling transaction; the
 * confirmation SMS is queued only after it commits.
 *
 * @param service what was paid for: HOTSPOT, TV, PPPOE or MANUAL
 * @param reference the M-Pesa receipt, or the manual payment's reference; one SMS per reference
 */
public record PaymentConfirmedEvent(String phone, String companyCode, BigDecimal amount, String reference,
                                    String service, Long customerIdxno) {
}
