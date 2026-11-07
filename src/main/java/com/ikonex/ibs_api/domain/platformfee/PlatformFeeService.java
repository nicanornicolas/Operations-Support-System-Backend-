package com.ikonex.ibs_api.domain.platformfee;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.investor.entity.InvestorBillingSnapshot;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The platform's register of system (maintenance) fees: what each investor owes under each
 * agreement, what has been paid, and the standing that follows from it.
 * <ul>
 *   <li>Each month-end statement adds one CHARGE, due on the company's due day (10th) of
 *       the following month; service is suspended from its suspend day (15th).</li>
 *   <li>A system administrator records each PAYMENT. Payments settle the oldest charge first.</li>
 *   <li>Standing of an agreement: GOOD (nothing owed), DUE (owed, not yet late), OVERDUE
 *       (past the due day), SUSPENDED (past the suspend day).</li>
 *   <li>A company is suspended only when every active agreement in it is suspended.</li>
 * </ul>
 * The register is append-only (the database refuses edits); a mistake is corrected with an
 * adjustment entry.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformFeeService {

    public static final String GOOD = "GOOD";
    public static final String DUE = "DUE";
    public static final String OVERDUE = "OVERDUE";
    public static final String SUSPENDED = "SUSPENDED";
    public static final String REASON_FEES = "PLATFORM_FEES";

    private static final ZoneId EAT = ZoneId.of("Africa/Nairobi");

    private final JdbcTemplate jdbc;
    private final TenantRunner tenantRunner;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyWork companyWork;
    private final AuditLogService auditLogService;
    private final PlatformLedgerService platformLedger;
    private final CompanyAgreementService companyAgreements;

    public record Terms(BigDecimal hotspotFeePercent, BigDecimal pppoeFeePerCustomer, int dueDay, int suspendDay) { }

    public record Standing(String status, BigDecimal balance, LocalDate oldestDueDate, LocalDate suspendDate) { }

    public record AgreementBalance(UUID agreementId, String agreementCode, String agreementName,
                                   UUID tenantId, String companyCode, String companyName,
                                   UUID investorId, String investorCode, String investorName,
                                   BigDecimal charged, BigDecimal paid, BigDecimal balance,
                                   LocalDate oldestDueDate, LocalDate suspendDate, String feeStatus,
                                   String kind) { }

    public record Entry(UUID id, String entryType, BigDecimal amount, String period, LocalDate dueDate,
                        String reference, String method, String notes, String createdBy, LocalDateTime createdAt) { }

    public record CompanyStatus(String companyCode, String companyStatus, boolean suspendedForFees, Terms terms,
                                BigDecimal totalOutstanding, LocalDate nextDueDate, LocalDate nextSuspendDate,
                                String standing, List<AgreementBalance> agreements) { }

    public record PaymentRequest(UUID agreementId, BigDecimal amount, String reference, String method, String notes) { }

    // ------------------------------------------------------------------ terms

    public Terms termsOf(UUID tenantId) {
        return jdbc.query("SELECT hotspot_fee_percent, pppoe_fee_per_customer, fee_due_day, fee_suspend_day "
                        + "FROM tenant_settings WHERE tenant_id = ?",
                rs -> rs.next()
                        ? new Terms(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getInt(3), rs.getInt(4))
                        : new Terms(new BigDecimal("3"), new BigDecimal("25"), 10, 15), tenantId);
    }

    @Transactional
    public Terms updateTerms(UUID tenantId, Terms terms) {
        requirePlatformAdmin();
        if (terms.hotspotFeePercent() == null || terms.pppoeFeePerCustomer() == null
                || terms.hotspotFeePercent().signum() < 0 || terms.hotspotFeePercent().compareTo(new BigDecimal("100")) > 0
                || terms.pppoeFeePerCustomer().signum() < 0
                || terms.dueDay() < 1 || terms.dueDay() > 27 || terms.suspendDay() > 28 || terms.suspendDay() <= terms.dueDay()) {
            throw new ApiException("Fee terms are not valid: the percentage is 0 to 100, the amount is not negative, "
                    + "the due day is 1 to 27 and the suspension day comes after it (at most 28).", HttpStatus.BAD_REQUEST);
        }
        int updated = jdbc.update("UPDATE tenant_settings SET hotspot_fee_percent = ?, pppoe_fee_per_customer = ?, "
                        + "fee_due_day = ?, fee_suspend_day = ?, updated_at = now() WHERE tenant_id = ?",
                terms.hotspotFeePercent(), terms.pppoeFeePerCustomer(), terms.dueDay(), terms.suspendDay(), tenantId);
        if (updated == 0) {
            throw new ApiException("Company not found", HttpStatus.NOT_FOUND);
        }
        companyAgreements.applyTerms(tenantId, terms.hotspotFeePercent(), terms.pppoeFeePerCustomer());
        audit("UPDATE", "System fee terms of company " + tenantId + " set to " + terms.hotspotFeePercent()
                + "% hotspot, " + terms.pppoeFeePerCustomer() + " per paying PPPoE customer, due day "
                + terms.dueDay() + ", suspension day " + terms.suspendDay()
                + " (the company's own agreement follows at once; investor agreements keep their rules)");
        return termsOf(tenantId);
    }

    // ------------------------------------------------------------------ charges and payments

    /** One charge per month-end statement; a statement already charged is left alone. */
    public void recordCharge(InvestorBillingSnapshot snapshot) {
        BigDecimal due = snapshot.getTotalMaintenanceDue();
        if (due == null || due.signum() <= 0) {
            return;
        }
        Terms terms = termsOf(snapshot.getCompanyId());
        YearMonth payMonth = YearMonth.parse(snapshot.getPeriodYearMonth()).plusMonths(1);
        jdbc.update("INSERT INTO platform_fee_entries (tenant_id, investor_id, agreement_id, snapshot_id, entry_type, "
                        + "amount, period_year_month, due_date, suspend_date, reference, created_by) "
                        + "VALUES (?, ?, ?, ?, 'CHARGE', ?, ?, ?, ?, ?, 'system') "
                        + "ON CONFLICT (snapshot_id) WHERE entry_type = 'CHARGE' DO NOTHING",
                snapshot.getCompanyId(), snapshot.getInvestorId(), snapshot.getAgreementId(), snapshot.getId(), due,
                snapshot.getPeriodYearMonth(), payMonth.atDay(terms.dueDay()), payMonth.atDay(terms.suspendDay()),
                snapshot.getSnapshotNumber());
        refreshAgreement(snapshot.getAgreementId(), LocalDate.now(EAT));
        refreshCompany(snapshot.getCompanyId());
        platformLedger.syncAfterCommit();
    }

    @Transactional
    public AgreementBalance recordPayment(PaymentRequest request) {
        requirePlatformAdmin();
        if (request.agreementId() == null || request.amount() == null || request.amount().signum() <= 0) {
            throw new ApiException("Name the agreement and an amount above zero.", HttpStatus.BAD_REQUEST);
        }
        if (request.reference() == null || request.reference().isBlank()) {
            throw new ApiException("Give the payment reference (M-Pesa code, bank reference or receipt number).",
                    HttpStatus.BAD_REQUEST);
        }
        Integer same = jdbc.queryForObject("SELECT count(*) FROM platform_fee_entries WHERE agreement_id = ? "
                + "AND entry_type = 'PAYMENT' AND reference = ?", Integer.class, request.agreementId(), request.reference().trim());
        if (same != null && same > 0) {
            throw new ApiException("A payment with reference " + request.reference().trim()
                    + " is already recorded for this agreement.", HttpStatus.CONFLICT);
        }
        Standing standing = writePayment(request, SecurityUtils.getCurrentUsername());
        audit("CREATE", "System fee payment of " + request.amount() + " (" + request.reference().trim()
                + ") recorded for agreement " + request.agreementId() + "; balance now " + standing.balance());
        return balances(null, null).stream().filter(b -> b.agreementId().equals(request.agreementId())).findFirst()
                .orElseThrow();
    }

    /**
     * A payment the paying side made itself and Safaricom confirmed ("Pay now"): no administrator
     * is involved. Must be called under the agreement's company, inside a transaction. A reference
     * already in the register is left alone, so a confirmation that arrives twice counts once.
     *
     * @return false when that reference was already recorded for the agreement
     */
    boolean recordConfirmedPayment(PaymentRequest request, String recordedBy) {
        Integer same = jdbc.queryForObject("SELECT count(*) FROM platform_fee_entries WHERE agreement_id = ? "
                + "AND entry_type = 'PAYMENT' AND reference = ?", Integer.class, request.agreementId(), request.reference().trim());
        if (same != null && same > 0) {
            return false;
        }
        Standing standing = writePayment(request, recordedBy);
        auditLogService.log(recordedBy, "FINANCE", "System fees", "CREATE", "System fee payment of " + request.amount()
                + " (" + request.reference().trim() + ") paid by M-Pesa prompt for agreement " + request.agreementId()
                + "; balance now " + standing.balance(), "PLATFORM_FEE", true);
        return true;
    }

    private Standing writePayment(PaymentRequest request, String recordedBy) {
        UUID[] owner = jdbc.query("SELECT tenant_id, investor_id FROM investor_agreements WHERE id = ?",
                rs -> rs.next() ? new UUID[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)} : null,
                request.agreementId());
        if (owner == null) {
            throw new ApiException("Agreement not found", HttpStatus.NOT_FOUND);
        }
        jdbc.update("INSERT INTO platform_fee_entries (tenant_id, investor_id, agreement_id, entry_type, amount, "
                        + "reference, method, notes, created_by) VALUES (?, ?, ?, 'PAYMENT', ?, ?, ?, ?, ?)",
                owner[0], owner[1], request.agreementId(), request.amount().negate(), request.reference().trim(),
                blankToNull(request.method()), blankToNull(request.notes()), recordedBy);
        Standing standing = refreshAgreement(request.agreementId(), LocalDate.now(EAT));
        if (standing.balance().signum() <= 0) {
            jdbc.update("UPDATE investor_billing_snapshots SET status = 'PAID' WHERE agreement_id = ? AND status <> 'PAID'",
                    request.agreementId());
        }
        refreshCompany(owner[0]);
        platformLedger.syncAfterCommit();
        return standing;
    }

    // ------------------------------------------------------------------ reading

    /**
     * One row per agreement; {@code null} means "any" for either filter. {@code kind} says who
     * pays: INVESTOR, the investor; COMPANY, the company itself for the routers no investor holds.
     */
    public List<AgreementBalance> balances(UUID tenantId, UUID investorId) {
        LocalDate today = LocalDate.now(EAT);
        return jdbc.query("""
                SELECT a.id, a.agreement_code, a.name, a.tenant_id, c.code, c.name, i.id, i.code, i.legal_name,
                       COALESCE(SUM(e.amount) FILTER (WHERE e.amount > 0), 0) AS charged,
                       COALESCE(-SUM(e.amount) FILTER (WHERE e.amount < 0), 0) AS paid,
                       a.kind
                  FROM investor_agreements a
                  JOIN companies c ON c.id = a.tenant_id
                  JOIN investors i ON i.id = a.investor_id
                  LEFT JOIN platform_fee_entries e ON e.agreement_id = a.id
                 WHERE (CAST(? AS uuid) IS NULL OR a.tenant_id = CAST(? AS uuid))
                   AND (CAST(? AS uuid) IS NULL OR a.investor_id = CAST(? AS uuid))
                 GROUP BY a.id, a.agreement_code, a.name, a.tenant_id, c.code, c.name, i.id, i.code, i.legal_name, a.kind
                 ORDER BY c.name, i.legal_name, a.agreement_code
                """, (rs, n) -> {
            UUID agreementId = rs.getObject(1, UUID.class);
            Standing standing = standing(agreementId, today);
            BigDecimal charged = rs.getBigDecimal(10);
            BigDecimal paid = rs.getBigDecimal(11);
            return new AgreementBalance(agreementId, rs.getString(2), rs.getString(3), rs.getObject(4, UUID.class),
                    rs.getString(5), rs.getString(6), rs.getObject(7, UUID.class), rs.getString(8), rs.getString(9),
                    charged, paid, charged.subtract(paid), standing.oldestDueDate(), standing.suspendDate(),
                    standing.status(), rs.getString(12));
        }, str(tenantId), str(tenantId), str(investorId), str(investorId));
    }

    /**
     * One statement month of each agreement charged for it: what that month's statement charged,
     * how much of it payments have covered (payments settle the oldest charge first, so a payment
     * belongs to a month only once every earlier month is settled), what is left of it, and its
     * standing (GOOD when covered). Keyed by agreement; agreements with no charge for the month
     * are absent.
     */
    public Map<UUID, MonthShare> monthShares(UUID tenantId, YearMonth month) {
        LocalDate today = LocalDate.now(EAT);
        Map<UUID, List<FeeLine>> lines = new LinkedHashMap<>();
        jdbc.query("""
                SELECT e.agreement_id, e.amount, e.due_date, e.suspend_date, e.created_at, e.period_year_month
                  FROM platform_fee_entries e
                 WHERE (CAST(? AS uuid) IS NULL OR e.tenant_id = CAST(? AS uuid))
                   AND e.agreement_id IN (SELECT c.agreement_id FROM platform_fee_entries c
                                           WHERE c.period_year_month = ? AND c.amount > 0)
                 ORDER BY e.agreement_id, COALESCE(e.due_date, e.created_at::date), e.created_at
                """, rs -> {
            LocalDate entered = rs.getTimestamp(5).toLocalDateTime().toLocalDate();
            LocalDate due = rs.getObject(3, LocalDate.class);
            LocalDate suspend = rs.getObject(4, LocalDate.class);
            lines.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(new FeeLine(
                    rs.getBigDecimal(2), due != null ? due : entered, suspend != null ? suspend : entered.plusDays(5),
                    rs.getString(6)));
        }, str(tenantId), str(tenantId), month.toString());
        Map<UUID, MonthShare> result = new LinkedHashMap<>();
        lines.forEach((agreement, list) -> result.put(agreement, monthShare(agreement, list, month.toString(), today)));
        return result;
    }

    public record MonthShare(UUID agreementId, BigDecimal charged, BigDecimal paid, BigDecimal outstanding,
                             LocalDate dueDate, LocalDate suspendDate, String status) { }

    /** One register line: a charge or adjustment (amount above zero) or a payment (below zero). */
    record FeeLine(BigDecimal amount, LocalDate due, LocalDate suspend, String period) { }

    /** The same oldest-first settling as {@link #standing}, narrowed to the lines of one month. */
    static MonthShare monthShare(UUID agreementId, List<FeeLine> lines, String month, LocalDate today) {
        BigDecimal left = BigDecimal.ZERO;
        for (FeeLine line : lines) {
            if (line.amount().signum() < 0) {
                left = left.add(line.amount().negate());
            }
        }
        BigDecimal charged = BigDecimal.ZERO;
        BigDecimal paid = BigDecimal.ZERO;
        FeeLine firstOpen = null;
        FeeLine first = null;
        for (FeeLine line : lines) {
            if (line.amount().signum() <= 0) {
                continue;
            }
            BigDecimal covered = left.min(line.amount());
            left = left.subtract(covered);
            if (month.equals(line.period())) {
                charged = charged.add(line.amount());
                paid = paid.add(covered);
                if (first == null) {
                    first = line;
                }
                if (firstOpen == null && covered.compareTo(line.amount()) < 0) {
                    firstOpen = line;
                }
            }
        }
        BigDecimal outstanding = charged.subtract(paid);
        if (firstOpen == null) {
            return new MonthShare(agreementId, charged, paid, outstanding,
                    first == null ? null : first.due(), first == null ? null : first.suspend(), GOOD);
        }
        String status = !today.isBefore(firstOpen.suspend()) ? SUSPENDED
                : today.isAfter(firstOpen.due()) ? OVERDUE : DUE;
        return new MonthShare(agreementId, charged, paid, outstanding, firstOpen.due(), firstOpen.suspend(), status);
    }

    public List<Entry> entries(UUID agreementId) {
        return jdbc.query("SELECT id, entry_type, amount, period_year_month, due_date, reference, method, notes, "
                        + "created_by, created_at FROM platform_fee_entries WHERE agreement_id = ? ORDER BY created_at, id",
                (rs, n) -> new Entry(rs.getObject(1, UUID.class), rs.getString(2), rs.getBigDecimal(3), rs.getString(4),
                        rs.getObject(5, LocalDate.class), rs.getString(6), rs.getString(7), rs.getString(8),
                        rs.getString(9), rs.getTimestamp(10).toLocalDateTime()), agreementId);
    }

    /** What a company's own staff see: terms, what is outstanding, by when, and the standing. */
    public CompanyStatus companyStatus(UUID tenantId) {
        List<AgreementBalance> agreements = balances(tenantId, null);
        String[] company = jdbc.query("SELECT c.code, ts.status, ts.suspended_reason FROM companies c "
                        + "LEFT JOIN tenant_settings ts ON ts.tenant_id = c.id WHERE c.id = ?",
                rs -> rs.next() ? new String[]{rs.getString(1), rs.getString(2), rs.getString(3)} : null, tenantId);
        if (company == null) {
            throw new ApiException("Company not found", HttpStatus.NOT_FOUND);
        }
        BigDecimal outstanding = BigDecimal.ZERO;
        LocalDate nextDue = null;
        LocalDate nextSuspend = null;
        String worst = GOOD;
        for (AgreementBalance b : agreements) {
            if (b.balance().signum() > 0) {
                outstanding = outstanding.add(b.balance());
                if (b.oldestDueDate() != null && (nextDue == null || b.oldestDueDate().isBefore(nextDue))) {
                    nextDue = b.oldestDueDate();
                    nextSuspend = b.suspendDate();
                }
            }
            if (rank(b.feeStatus()) > rank(worst)) {
                worst = b.feeStatus();
            }
        }
        boolean suspended = SUSPENDED.equalsIgnoreCase(company[1]) && REASON_FEES.equals(company[2]);
        return new CompanyStatus(company[0], company[1], suspended, termsOf(tenantId), outstanding, nextDue,
                nextSuspend, worst, agreements);
    }

    // ------------------------------------------------------------------ standing

    /** Payments settle the oldest charge first; the first charge left unpaid decides the standing. */
    public Standing standing(UUID agreementId, LocalDate today) {
        record Line(BigDecimal amount, LocalDate due, LocalDate suspend) { }
        List<Line> owed = new ArrayList<>();
        BigDecimal[] credit = {BigDecimal.ZERO};
        jdbc.query("SELECT amount, due_date, suspend_date, created_at FROM platform_fee_entries "
                + "WHERE agreement_id = ? ORDER BY COALESCE(due_date, created_at::date), created_at", rs -> {
            BigDecimal amount = rs.getBigDecimal(1);
            if (amount.signum() < 0) {
                credit[0] = credit[0].add(amount.negate());
            } else {
                // an adjustment that adds to the debt is due the day it is entered
                LocalDate entered = rs.getTimestamp(4).toLocalDateTime().toLocalDate();
                LocalDate due = rs.getObject(2, LocalDate.class);
                LocalDate suspend = rs.getObject(3, LocalDate.class);
                owed.add(new Line(amount, due != null ? due : entered, suspend != null ? suspend : entered.plusDays(5)));
            }
        }, agreementId);
        BigDecimal left = credit[0];
        BigDecimal balance = BigDecimal.ZERO;
        Line firstUnpaid = null;
        for (Line line : owed) {
            BigDecimal covered = left.min(line.amount());
            left = left.subtract(covered);
            BigDecimal open = line.amount().subtract(covered);
            if (open.signum() > 0) {
                balance = balance.add(open);
                if (firstUnpaid == null) {
                    firstUnpaid = line;
                }
            }
        }
        balance = balance.subtract(left);          // money paid ahead shows as a negative balance
        if (firstUnpaid == null) {
            return new Standing(GOOD, balance, null, null);
        }
        String status = !today.isBefore(firstUnpaid.suspend()) ? SUSPENDED
                : today.isAfter(firstUnpaid.due()) ? OVERDUE : DUE;
        return new Standing(status, balance, firstUnpaid.due(), firstUnpaid.suspend());
    }

    Standing refreshAgreement(UUID agreementId, LocalDate today) {
        Standing standing = standing(agreementId, today);
        jdbc.update("UPDATE investor_agreements SET fee_status = ?, fee_status_at = now() "
                + "WHERE id = ? AND fee_status IS DISTINCT FROM ?", standing.status(), agreementId, standing.status());
        return standing;
    }

    /** Suspended only when every active agreement is; released as soon as one is not. */
    void refreshCompany(UUID tenantId) {
        Integer[] counts = jdbc.query("SELECT count(*), count(*) FILTER (WHERE fee_status = 'SUSPENDED') "
                        + "FROM investor_agreements WHERE tenant_id = ? AND status = 'ACTIVE'",
                rs -> rs.next() ? new Integer[]{rs.getInt(1), rs.getInt(2)} : new Integer[]{0, 0}, tenantId);
        boolean allBehind = counts[0] > 0 && counts[0].equals(counts[1]);
        if (allBehind) {
            int changed = jdbc.update("UPDATE tenant_settings SET status = 'SUSPENDED', suspended_reason = ?, "
                    + "updated_at = now() WHERE tenant_id = ? AND status = 'ACTIVE'", REASON_FEES, tenantId);
            if (changed > 0) {
                log.warn("PLATFORM_FEES company {} suspended: every active agreement is past its suspension day", tenantId);
            }
        } else {
            int changed = jdbc.update("UPDATE tenant_settings SET status = 'ACTIVE', suspended_reason = NULL, "
                    + "updated_at = now() WHERE tenant_id = ? AND status = 'SUSPENDED' AND suspended_reason = ?",
                    tenantId, REASON_FEES);
            if (changed > 0) {
                log.info("PLATFORM_FEES company {} released from fee suspension", tenantId);
            }
        }
    }

    /** Once a day, shortly after midnight Nairobi time: a due or suspension day may have passed. */
    @Scheduled(cron = "0 20 0 * * *", zone = "Africa/Nairobi")
    public void refreshDaily() {
        // a company added since yesterday gets its standing agreement before the standings are worked out
        companyAgreements.ensureAllQuietly();
        tenantRunner.callAsPlatform("job:platform-fee-standing", () -> {
            refreshAll();
            return null;
        });
        // anything a failed posting left behind is brought into the ledgers here
        platformLedger.syncQuietly();
    }

    /**
     * Reads every company's agreements (platform scope reads all), then updates each company
     * under that company: under row security platform scope writes nothing.
     */
    public int refreshAll() {
        LocalDate today = LocalDate.now(EAT);
        List<UUID[]> agreements = jdbc.query("SELECT id, tenant_id FROM investor_agreements WHERE status = 'ACTIVE'",
                (rs, n) -> new UUID[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)});
        java.util.Map<UUID, List<UUID>> byCompany = new java.util.LinkedHashMap<>();
        for (UUID[] agreement : agreements) {
            byCompany.computeIfAbsent(agreement[1], k -> new java.util.ArrayList<>()).add(agreement[0]);
        }
        // a company whose agreements all ended must not stay suspended
        jdbc.queryForList("SELECT tenant_id FROM tenant_settings WHERE suspended_reason = ?", UUID.class, REASON_FEES)
                .forEach(tenant -> byCompany.computeIfAbsent(tenant, k -> new java.util.ArrayList<>()));
        byCompany.forEach((tenant, ids) -> {
            try {
                companyWork.runUnder(tenant, "job:platform-fee-standing", () -> {
                    ids.forEach(id -> refreshAgreement(id, today));
                    refreshCompany(tenant);
                });
            } catch (RuntimeException e) {
                log.error("PLATFORM_FEES standing refresh failed for company {}: {}", tenant, e.getMessage(), e);
            }
        });
        return agreements.size();
    }

    /** Company of an agreement, read with plain JDBC (any company; null when there is no such agreement). */
    public UUID companyOfAgreement(UUID agreementId) {
        return tenantRunner.callAsPlatform("platform-fee:lookup", () -> jdbc.query(
                "SELECT tenant_id FROM investor_agreements WHERE id = ?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, agreementId));
    }

    // ------------------------------------------------------------------ helpers

    private static int rank(String status) {
        return switch (status == null ? GOOD : status) {
            case SUSPENDED -> 3;
            case OVERDUE -> 2;
            case DUE -> 1;
            default -> 0;
        };
    }

    private static String str(UUID id) {
        return id == null ? null : id.toString();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private void requirePlatformAdmin() {
        if (!SecurityUtils.isPlatformAdmin()) {
            throw new ApiException("Only a system administrator may do this.", HttpStatus.FORBIDDEN);
        }
    }

    private void audit(String action, String description) {
        auditLogService.log(SecurityUtils.getCurrentUsername(), "FINANCE", "System fees", action, description,
                "PLATFORM_FEE", true);
    }
}
