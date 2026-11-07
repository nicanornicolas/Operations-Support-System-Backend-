package com.ikonex.ibs_api.domain.platformfee;

import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.FeeLine;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.MonthShare;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** One month of an agreement's fee register: payments settle the oldest month first. */
class PlatformFeeMonthShareTest {

    private static final UUID AGREEMENT = UUID.randomUUID();

    private static FeeLine charge(String amount, String month, String due, String suspend) {
        return new FeeLine(new BigDecimal(amount), LocalDate.parse(due), LocalDate.parse(suspend), month);
    }

    private static FeeLine payment(String amount, String day) {
        return new FeeLine(new BigDecimal(amount).negate(), LocalDate.parse(day), LocalDate.parse(day).plusDays(5), null);
    }

    private static final FeeLine SEPTEMBER = charge("300.00", "2026-09", "2026-10-10", "2026-10-15");
    private static final FeeLine OCTOBER = charge("500.00", "2026-10", "2026-11-10", "2026-11-15");

    @Test
    void aPaymentGoesToTheOlderMonthFirst() {
        // 400 paid: September's 300 is settled, October gets the other 100
        List<FeeLine> lines = List.of(SEPTEMBER, payment("400.00", "2026-10-20"), OCTOBER);
        MonthShare sept = PlatformFeeService.monthShare(AGREEMENT, lines, "2026-09", LocalDate.parse("2026-11-07"));
        MonthShare oct = PlatformFeeService.monthShare(AGREEMENT, lines, "2026-10", LocalDate.parse("2026-11-07"));

        assertEquals(0, new BigDecimal("300.00").compareTo(sept.paid()));
        assertEquals(0, BigDecimal.ZERO.compareTo(sept.outstanding()));
        assertEquals(PlatformFeeService.GOOD, sept.status());

        assertEquals(0, new BigDecimal("500.00").compareTo(oct.charged()));
        assertEquals(0, new BigDecimal("100.00").compareTo(oct.paid()));
        assertEquals(0, new BigDecimal("400.00").compareTo(oct.outstanding()));
        assertEquals(PlatformFeeService.DUE, oct.status());
        assertEquals(LocalDate.parse("2026-11-10"), oct.dueDate());
    }

    @Test
    void anUnpaidMonthTakesItsStandingFromItsOwnDates() {
        List<FeeLine> lines = List.of(SEPTEMBER, OCTOBER);
        assertEquals(PlatformFeeService.SUSPENDED,
                PlatformFeeService.monthShare(AGREEMENT, lines, "2026-09", LocalDate.parse("2026-11-07")).status());
        assertEquals(PlatformFeeService.DUE,
                PlatformFeeService.monthShare(AGREEMENT, lines, "2026-10", LocalDate.parse("2026-11-07")).status());
        assertEquals(PlatformFeeService.OVERDUE,
                PlatformFeeService.monthShare(AGREEMENT, lines, "2026-10", LocalDate.parse("2026-11-12")).status());
    }

    @Test
    void aMonthWithNoChargeIsEmpty() {
        MonthShare none = PlatformFeeService.monthShare(AGREEMENT, List.of(SEPTEMBER), "2026-08", LocalDate.parse("2026-11-07"));
        assertEquals(0, BigDecimal.ZERO.compareTo(none.charged()));
        assertEquals(PlatformFeeService.GOOD, none.status());
        assertNull(none.dueDate());
    }

    @Test
    void moneyPaidAheadDoesNotCountAsPaidBeyondTheCharge() {
        List<FeeLine> lines = List.of(payment("1000.00", "2026-10-01"), SEPTEMBER);
        MonthShare sept = PlatformFeeService.monthShare(AGREEMENT, lines, "2026-09", LocalDate.parse("2026-11-07"));
        assertEquals(0, new BigDecimal("300.00").compareTo(sept.paid()));
        assertEquals(0, BigDecimal.ZERO.compareTo(sept.outstanding()));
    }
}
