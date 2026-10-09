package com.ikonex.ibs_api.networkdevice.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The M-Pesa answers seen on production, and what the portal is told for each. */
class PaymentOutcomeCategoryTest {

    @Test
    void failedAnswersBecomeACategoryTheCustomerCanActOn() {
        assertEquals("UNREACHABLE", HotspotSessionService.paymentOutcomeCategory("FAILED: DS timeout user cannot be reached."));
        assertEquals("CANCELLED", HotspotSessionService.paymentOutcomeCategory("FAILED: Request Cancelled by user."));
        assertEquals("NO_RESPONSE", HotspotSessionService.paymentOutcomeCategory("FAILED: No response from user."));
        assertEquals("INSUFFICIENT_FUNDS", HotspotSessionService.paymentOutcomeCategory("FAILED: The balance is insufficient for the transaction."));
        assertEquals("WRONG_PIN", HotspotSessionService.paymentOutcomeCategory("FAILED: The initiator information is invalid PIN."));
        assertEquals("FAILED", HotspotSessionService.paymentOutcomeCategory("FAILED: System internal error."));
    }

    @Test
    void aPaymentStillWaitingOrPaidHasNoOutcome() {
        assertNull(HotspotSessionService.paymentOutcomeCategory(null));
        assertNull(HotspotSessionService.paymentOutcomeCategory("PENDING_USER_PIN"));
        assertNull(HotspotSessionService.paymentOutcomeCategory("COMPLETED"));
        assertNull(HotspotSessionService.paymentOutcomeCategory("PAID_GL_POSTED"));
    }
}
