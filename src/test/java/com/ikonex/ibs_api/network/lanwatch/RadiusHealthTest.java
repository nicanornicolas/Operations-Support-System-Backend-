package com.ikonex.ibs_api.network.lanwatch;

import com.ikonex.ibs_api.network.lanwatch.RadiusHealth.Counters;
import com.ikonex.ibs_api.network.lanwatch.RadiusHealth.Status;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Figures from BEESMART C - WESTLANDS on 2026-10-14, before and after its password was fixed. */
class RadiusHealthTest {

    @Test
    void requestsThatAllGoUnansweredMeanNoCustomerCanSignIn() {
        RadiusHealth.Verdict verdict = RadiusHealth.judge(
                new Counters(1065, 0, 0, 1065, 0), new Counters(1060, 0, 0, 1060, 0), null);
        assertEquals(Status.NOT_WORKING, verdict.status());
        assertEquals(5, verdict.unanswered());
    }

    @Test
    void oneAnswerInTheWindowIsEnoughEvenWhenItIsANo() {
        // after Reprovision: 3 accepts, 1 reject, while the old timeouts are still in the totals
        assertEquals(Status.WORKING, RadiusHealth.judge(
                new Counters(1082, 3, 1, 1078, 0), new Counters(1065, 0, 0, 1065, 0), null).status());
        assertEquals(Status.WORKING, RadiusHealth.judge(
                new Counters(11, 0, 1, 10, 0), new Counters(10, 0, 0, 10, 0), null).status());
    }

    @Test
    void aSingleLostRequestIsNotAnAlarm() {
        assertEquals(Status.NO_ATTEMPTS, RadiusHealth.judge(
                new Counters(101, 90, 5, 6, 0), new Counters(100, 90, 5, 5, 0), null).status());
    }

    @Test
    void nobodyTryingSaysNothing() {
        assertEquals(Status.NO_ATTEMPTS, RadiusHealth.judge(
                new Counters(100, 90, 5, 5, 0), new Counters(100, 90, 5, 5, 0), null).status());
    }

    @Test
    void totalsThatWentDownMeanARestartAndCountFromZero() {
        assertEquals(Status.WORKING, RadiusHealth.judge(
                new Counters(4, 4, 0, 0, 0), new Counters(1082, 3, 1, 1078, 0), null).status());
        assertEquals(Status.NOT_WORKING, RadiusHealth.judge(
                new Counters(4, 0, 0, 4, 0), new Counters(1082, 3, 1, 1078, 0), null).status());
    }

    @Test
    void repliesTheRouterCannotAcceptCountAsUnanswered() {
        assertEquals(Status.NOT_WORKING, RadiusHealth.judge(
                new Counters(20, 0, 0, 10, 10), new Counters(14, 0, 0, 7, 7), null).status());
    }

    @Test
    void missingReadingsAndMissingSetupAreSaidAsSuch() {
        assertEquals(Status.UNKNOWN, RadiusHealth.judge(new Counters(5, 5, 0, 0, 0), null, null).status());
        assertEquals(Status.UNKNOWN, RadiusHealth.judge(null, new Counters(5, 5, 0, 0, 0), null).status());
        assertEquals(Status.NOT_SET_UP, RadiusHealth.judge(null, null, RadiusHealth.NO_RADIUS_ENTRY).status());
    }
}
