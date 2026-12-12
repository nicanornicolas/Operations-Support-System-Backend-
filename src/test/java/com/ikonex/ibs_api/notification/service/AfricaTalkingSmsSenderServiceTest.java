package com.ikonex.ibs_api.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How Africa's Talking answers are turned into "sent", "try again" or "give up". */
class AfricaTalkingSmsSenderServiceTest {

    private final AfricaTalkingSmsSenderService sender =
            new AfricaTalkingSmsSenderService(null, null, new ObjectMapper());

    private static String recipient(int code, String status) {
        return "{\"SMSMessageData\":{\"Message\":\"Sent to 1/1 Total Cost: KES 0.8000\",\"Recipients\":[{"
                + "\"statusCode\":" + code + ",\"number\":\"+254712345678\",\"status\":\"" + status + "\","
                + "\"cost\":\"KES 0.8000\",\"messageId\":\"ATXid_1\"}]}}";
    }

    @Test
    void successIsAcceptedWithMessageIdAndCost() {
        SmsSendResult result = sender.parse(recipient(101, "Success"));
        assertTrue(result.accepted());
        assertEquals("ATXid_1", result.messageId());
        assertEquals("KES 0.8000", result.cost());
        assertEquals("Success", result.providerStatus());
    }

    @Test
    void insufficientBalanceIsRetried() {
        SmsSendResult result = sender.parse(recipient(405, "InsufficientBalance"));
        assertFalse(result.accepted());
        assertTrue(result.retryable());
    }

    @Test
    void invalidPhoneNumberIsNotRetried() {
        SmsSendResult result = sender.parse(recipient(403, "InvalidPhoneNumber"));
        assertFalse(result.accepted());
        assertFalse(result.retryable());
    }

    @Test
    void answerWithoutRecipientsIsRejectedWithTheProvidersReason() {
        SmsSendResult result = sender.parse("{\"SMSMessageData\":{\"Message\":\"InvalidSenderId\",\"Recipients\":[]}}");
        assertFalse(result.accepted());
        assertFalse(result.retryable());
        assertEquals("InvalidSenderId", result.providerStatus());
    }

    @Test
    void unreadableAnswerIsNotResentBecauseTheMessageMayHaveGone() {
        SmsSendResult result = sender.parse("<html>gateway</html>");
        assertFalse(result.accepted());
        assertFalse(result.retryable());
    }

    @Test
    void blankPhoneOrMessageNeverReachesTheProvider() {
        assertFalse(sender.sendSms(" ", "hello").accepted());
        assertFalse(sender.sendSms("+254712345678", "").accepted());
    }
}
