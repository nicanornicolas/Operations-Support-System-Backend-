package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.common.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Owner's rules of 2026-10-08. No signed-in user here, so the caller is never an administrator. */
class TimeAdjustmentRulesTest {

    private final TimeAdjustmentRules rules = new TimeAdjustmentRules();

    @Test
    void packagesOfOneDayOrLessCannotBePaused() {
        assertEquals(0, rules.pausesAllowed(1));
        assertEquals(0, rules.pausesAllowed(24));
        ApiException ex = assertThrows(ApiException.class, () -> rules.requireMayPause(24, 0));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void weeklyGetsThreePausesAndMonthlyFive() {
        assertEquals(3, rules.pausesAllowed(168));
        assertEquals(3, rules.pausesAllowed(48));
        assertEquals(5, rules.pausesAllowed(720));
        assertDoesNotThrow(() -> rules.requireMayPause(168, 2));
        assertThrows(ApiException.class, () -> rules.requireMayPause(168, 3));
        assertDoesNotThrow(() -> rules.requireMayPause(720, 4));
        assertThrows(ApiException.class, () -> rules.requireMayPause(720, 5));
    }

    @Test
    void staffMayAddUpToOneDayAndMoreNeedsAnAdministrator() {
        assertDoesNotThrow(() -> rules.requireMayAdd(30));
        assertDoesNotThrow(() -> rules.requireMayAdd(1440));
        ApiException ex = assertThrows(ApiException.class, () -> rules.requireMayAdd(1441));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
    }

    @Test
    void zeroNegativeAndAbsurdAmountsAreRefused() {
        assertThrows(ApiException.class, () -> rules.requireMayAdd(0));
        assertThrows(ApiException.class, () -> rules.requireMayAdd(-5));
        assertThrows(ApiException.class, () -> rules.requireMayAdd(50_000));
    }

    @Test
    void aReasonIsRequired() {
        assertThrows(ApiException.class, () -> rules.requireReason(" "));
        assertEquals("Customer travelling", rules.requireReason("  Customer travelling "));
    }
}
