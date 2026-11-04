package com.ikonex.ibs_api.domain.investor.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Everything about one investor for one month, as their own page and the administrators'
 * investor page show it: what their routers took in, what is credited to them, the system
 * fee on that, what they have paid, and the agreements behind it.
 *
 * <p>"Took in" is all a router took over the whole month, whoever it was credited to;
 * "credited" is what was taken while the router was this investor's. The fee is worked out
 * exactly as the month-end statement does (hotspot income includes TV; PPPoE per customer
 * who paid in the month).</p>
 */
public record InvestorPortfolio(
        Party investor,
        String period,
        LocalDate from,
        LocalDate to,
        /** The one company this view is narrowed to; null for all the investor's companies. */
        String companyCode,
        Totals totals,
        List<RouterLine> routers,
        List<DayLine> daily,
        List<MonthLine> months,
        List<AgreementLine> agreements,
        /** Login accounts of the investor; shown to a platform administrator only. */
        List<Account> accounts
) {

    public record Party(UUID id, String code, String name, String contactName, String phone, String email,
                        String status) {
    }

    public record Totals(
            BigDecimal tookIn,
            BigDecimal creditedHotspot,
            BigDecimal creditedTv,
            BigDecimal creditedPppoe,
            BigDecimal credited,
            int hotspotPurchases,
            int tvPurchases,
            int pppoePayingCustomers,
            BigDecimal hotspotFee,
            BigDecimal pppoeFee,
            BigDecimal fee,
            BigDecimal net,
            /** System fee charged on issued statements, paid, and still owed: all time. */
            BigDecimal feeCharged,
            BigDecimal feePaid,
            BigDecimal feeOutstanding,
            LocalDate nextDueDate,
            LocalDate suspendDate,
            /** GOOD, DUE, OVERDUE or SUSPENDED: the worst standing of the investor's agreements. */
            String standing
    ) {
    }

    public record RouterLine(
            long routerId,
            String routerName,
            String stationName,
            String companyCode,
            String companyName,
            UUID agreementId,
            String agreementCode,
            LocalDateTime ownedFrom,
            LocalDateTime ownedUntil,
            LocalDateTime lastSeen,
            BigDecimal tookIn,
            BigDecimal creditedHotspot,
            BigDecimal creditedTv,
            BigDecimal creditedPppoe,
            BigDecimal credited,
            int hotspotPurchases,
            int tvPurchases,
            int pppoePayingCustomers,
            /** This router's share of its agreement's fee for the month. */
            BigDecimal fee,
            BigDecimal net
    ) {
    }

    public record DayLine(LocalDate day, BigDecimal hotspot, BigDecimal tv, BigDecimal pppoe) {
    }

    /** One month of the trend: credited by service, and the fee (from the statement, or worked out). */
    public record MonthLine(String period, BigDecimal hotspot, BigDecimal tv, BigDecimal pppoe, BigDecimal fee,
                            boolean feeFromStatement) {
    }

    public record AgreementLine(
            UUID id,
            String code,
            String name,
            String companyCode,
            String companyName,
            LocalDate startDate,
            LocalDate endDate,
            String status,
            List<Rule> rules,
            List<String> routerNames,
            /** The month's statement figures, worked out now: base, payers and fee. */
            BigDecimal hotspotBase,
            int pppoePayers,
            BigDecimal hotspotFee,
            BigDecimal pppoeFee,
            BigDecimal fee,
            BigDecimal feeCharged,
            BigDecimal feePaid,
            BigDecimal feeOutstanding,
            String standing,
            LocalDate oldestDueDate,
            LocalDate suspendDate,
            List<Statement> statements
    ) {
    }

    public record Rule(String serviceType, String calculationBasis, BigDecimal rate) {
    }

    /** {@code id}: the statement's PDF is at .../statements/{id}/pdf. */
    public record Statement(UUID id, String number, String period, BigDecimal hotspotGross, int pppoePayers,
                            BigDecimal fee, String status) {
    }

    public record Account(String username, String fullName, boolean active) {
    }
}
