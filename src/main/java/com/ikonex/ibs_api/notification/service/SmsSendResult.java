package com.ikonex.ibs_api.notification.service;

/**
 * What the SMS provider said about one message.
 *
 * @param accepted        the provider took the message for delivery
 * @param retryable       when not accepted: trying again later could work (balance, routing,
 *                        provider fault) as opposed to a problem with the message itself
 *                        (bad number, blocked recipient, sender name not approved)
 * @param providerStatus  the provider's own status word, e.g. "Success", "InsufficientBalance"
 * @param messageId       the provider's id for the message, for tracing a delivery query
 * @param cost            the provider's stated cost, e.g. "KES 0.8000"
 * @param error           a short reason when not accepted
 */
public record SmsSendResult(boolean accepted, boolean retryable, String providerStatus,
                            String messageId, String cost, String error) {

    public static SmsSendResult accepted(String providerStatus, String messageId, String cost) {
        return new SmsSendResult(true, false, providerStatus, messageId, cost, null);
    }

    public static SmsSendResult rejected(String providerStatus, String error) {
        return new SmsSendResult(false, false, providerStatus, null, null, error);
    }

    public static SmsSendResult retryable(String providerStatus, String error) {
        return new SmsSendResult(false, true, providerStatus, null, null, error);
    }
}
