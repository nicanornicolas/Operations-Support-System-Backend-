package com.ikonex.ibs_api.bulkalerts.core.delivery;

import java.math.BigDecimal;

/**
 * Outcome of one delivery attempt.
 *
 * @param retryable true for temporary problems (timeouts, provider outage);
 *                  false for problems a retry cannot fix (bad number, bad credentials)
 */
public record SendResult(boolean success, boolean retryable, String providerMessageId,
                         String providerResponse, String error, BigDecimal cost) {

    public static SendResult sent(String providerMessageId, String providerResponse, BigDecimal cost) {
        return new SendResult(true, false, providerMessageId, providerResponse, null, cost);
    }

    public static SendResult retry(String error, String providerResponse) {
        return new SendResult(false, true, null, providerResponse, error, null);
    }

    public static SendResult permanentFailure(String error, String providerResponse) {
        return new SendResult(false, false, null, providerResponse, error, null);
    }
}
