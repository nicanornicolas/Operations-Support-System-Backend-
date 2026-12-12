package com.ikonex.ibs_api.paymentintegration.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B2 — the automated sweep covers YESTERDAY and TODAY, in East Africa Time.
 *
 * A fixed clock makes the calendar-day assertions deterministic at any hour: 21:30 UTC is
 * already the next day in Nairobi, which is the only window where a zone bug is observable.
 */
class DarajaPullReconciliationServiceTest {

    /** 21:30 UTC on 1 Oct = 00:30 on 2 Oct in Nairobi. */
    private static final Instant BUG_WINDOW = Instant.parse("2026-10-01T21:30:00Z");
    private static final LocalDate EAT_TODAY = LocalDate.of(2026, 10, 2);
    private static final LocalDate UTC_TODAY = LocalDate.of(2026, 10, 1);

    private DarajaReconciliationService daraja;

    private LocalDate summaryDate() {
        return new DarajaReconciliationService.ReconciliationSummary(
                EAT_TODAY, 0, 0, 0, 0, 0, 0, 0).day();
    }

    private DarajaReconciliationService stubbedService() {
        daraja = mock(DarajaReconciliationService.class);
        when(daraja.reconcileWindow(any())).thenReturn(
                new DarajaReconciliationService.ReconciliationSummary(
                        EAT_TODAY, 1, 1, 1, 0, 0, 0, 0));
        return daraja;
    }

    private List<LocalDate> sweptDays(Clock clock) {
        new DarajaPullReconciliationService(stubbedService(), clock).reconcilePullTransactions();
        ArgumentCaptor<LocalDate> days = ArgumentCaptor.forClass(LocalDate.class);
        verify(daraja, times(2)).reconcileWindow(days.capture());
        return days.getAllValues();
    }

    @Test
    void sweepsBothTodayAndYesterday() {
        List<LocalDate> days = sweptDays(Clock.fixed(BUG_WINDOW, ZoneOffset.UTC));

        assertEquals(2, days.size());
        assertTrue(days.contains(EAT_TODAY), "today must be swept");
        assertTrue(days.contains(EAT_TODAY.minusDays(1)), "yesterday must be swept too");
    }

    @Test
    void yesterdayIsSweptFirstSoAFailureCostsTheOpenDay() {
        List<LocalDate> days = sweptDays(Clock.fixed(BUG_WINDOW, ZoneOffset.UTC));

        assertEquals(EAT_TODAY.minusDays(1), days.get(0),
                "the closed day is swept first so the incomplete window, if any, is today");
        assertEquals(EAT_TODAY, days.get(1));
    }

    @Test
    void theWindowFollowsEastAfricaTimeNotTheClockInstantZone() {
        List<LocalDate> days = sweptDays(Clock.fixed(BUG_WINDOW, ZoneOffset.UTC));

        assertTrue(days.contains(EAT_TODAY),
                "at 21:30 UTC the EAT date is already the next day; resolving in the JVM default "
                        + "zone would reconcile " + UTC_TODAY + " and miss a whole day");
        assertNotEquals(UTC_TODAY, days.get(1));
    }

    @Test
    void aFailureOnOneDayStillSweepsTheOther() {
        stubbedService();
        when(daraja.reconcileWindow(any())).thenThrow(new ReconciliationException("safaricom down", null));

        assertThrows(ReconciliationException.class,
                () -> new DarajaPullReconciliationService(daraja, Clock.fixed(BUG_WINDOW, ZoneOffset.UTC))
                        .reconcilePullTransactions());

        verify(daraja, times(2)).reconcileWindow(any());
    }

    @Test
    void aPartialFailureIsStillSurfacedSoTheSchedulerDoesNotReportSuccess() {
        stubbedService();
        when(daraja.reconcileWindow(EAT_TODAY.minusDays(1)))
                .thenThrow(new ReconciliationException("yesterday failed", null));
        when(daraja.reconcileWindow(EAT_TODAY)).thenReturn(
                new DarajaReconciliationService.ReconciliationSummary(
                        EAT_TODAY, 1, 1, 1, 0, 0, 0, 0));

        assertThrows(ReconciliationException.class,
                () -> new DarajaPullReconciliationService(daraja, Clock.fixed(BUG_WINDOW, ZoneOffset.UTC))
                        .reconcilePullTransactions());

        verify(daraja).reconcileWindow(EAT_TODAY);
    }

    @Test
    void bothDaysSucceedWithoutThrowing() {
        assertEquals(EAT_TODAY, summaryDate());

        new DarajaPullReconciliationService(stubbedService(), Clock.fixed(BUG_WINDOW, ZoneOffset.UTC))
                .reconcilePullTransactions();

        verify(daraja, times(2)).reconcileWindow(any());
    }
}