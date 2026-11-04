package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.entity.InvestorBillingSnapshot;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlert;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertService;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;

/**
 * Tells an investor their month-end statement is ready (owner request, 2026-11-04): an email
 * with the month's figures, the fee, when it is due, and where to download the PDF. Email
 * only: the fee reminders already send a text when a statement with a fee is issued.
 *
 * <p>The PDF itself is not attached: it is downloaded after signing in, so a statement is
 * never left in an inbox for anyone else to open.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InvestorStatementNotice {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final StaffAlertService staffAlerts;
    private final JdbcTemplate jdbc;

    /** Raised once per statement; never throws (a statement is never refused for its email). */
    public void announce(InvestorBillingSnapshot statement, InvestorAgreement agreement) {
        try {
            if (statement == null || agreement == null || "COMPANY".equals(agreement.getKind())) {
                return;
            }
            YearMonth period = YearMonth.parse(statement.getPeriodYearMonth());
            String month = period.format(MONTH);
            String company = jdbc.query("SELECT name FROM companies WHERE id = ?",
                    rs -> rs.next() ? rs.getString(1) : null, statement.getCompanyId());
            LocalDate[] dates = jdbc.query("""
                    SELECT due_date, suspend_date FROM platform_fee_entries
                     WHERE snapshot_id = ? AND entry_type = 'CHARGE'
                    """, rs -> rs.next() ? new LocalDate[]{rs.getObject(1, LocalDate.class), rs.getObject(2, LocalDate.class)}
                    : null, statement.getId());
            raise(statement, agreement, period, body(statement, agreement, month, company, dates));
        } catch (RuntimeException ex) {
            log.error("[STATEMENT-READY] {} could not be announced: {}", statement == null ? null : statement.getSnapshotNumber(),
                    ex.getMessage(), ex);
        }
    }

    void raise(InvestorBillingSnapshot statement, InvestorAgreement agreement, YearMonth period, String body) {
        staffAlerts.raise(new StaffAlert(StaffAlertType.STATEMENT_READY, statement.getCompanyId(),
                "statement-ready:" + statement.getId(),
                "Your statement for " + period.format(MONTH) + " is ready (" + statement.getSnapshotNumber() + ")",
                body, "/finance/investor?period=" + period, null,
                StaffAlert.Audience.roles(Set.of()).withInvestor(agreement.getInvestorId())));
    }

    static String body(InvestorBillingSnapshot s, InvestorAgreement a, String month, String company, LocalDate[] dates) {
        StringBuilder text = new StringBuilder();
        text.append("Your month-end statement ").append(s.getSnapshotNumber()).append(" for ").append(month)
                .append(" is ready.\n\n")
                .append("Company: ").append(company == null ? "-" : company).append('\n')
                .append("Agreement: ").append(a.getName()).append(" (").append(a.getAgreementCode()).append(")\n\n")
                .append("Hotspot and TV revenue credited to you: KSh ").append(money(s.getHotspotGrossRevenue())).append('\n')
                .append("PPPoE customers who paid: ").append(s.getActivePppoeSubscribers() == null ? 0 : s.getActivePppoeSubscribers()).append('\n')
                .append("System fee: KSh ").append(money(s.getTotalMaintenanceDue())).append('\n');
        if (dates != null && dates[0] != null) {
            text.append("\nThe fee is due by ").append(dates[0].format(DAY));
            if (dates[1] != null) {
                text.append("; service on these routers is suspended from ").append(dates[1].format(DAY))
                        .append(" while it is unpaid");
            }
            text.append(". Pay it from your investor page: Pay the system fee.\n");
        } else {
            text.append("\nNothing is due for this month.\n");
        }
        text.append("\nSign in to see the details by router and to download the statement as a PDF.");
        return text.toString();
    }

    private static String money(BigDecimal value) {
        return String.format(Locale.ENGLISH, "%,.2f", (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP));
    }
}
