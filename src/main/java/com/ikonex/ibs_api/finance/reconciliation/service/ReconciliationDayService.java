package com.ikonex.ibs_api.finance.reconciliation.service;

import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.finance.payment.service.PaymentsReceivedService;
import com.ikonex.ibs_api.finance.reconciliation.dto.ReconciliationDayResponse;
import com.ikonex.ibs_api.finance.reconciliation.dto.ReconciliationDayResponse.AttentionItem;
import com.ikonex.ibs_api.finance.reconciliation.dto.ReconciliationDayResponse.SafaricomCheck;
import com.ikonex.ibs_api.finance.reconciliation.dto.ReconciliationDayResponse.Story;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Reconciliation told as outcomes for one Africa/Nairobi day.
 * <p>
 * Money in = ledger debits to 1110. Connection outcomes reuse the evidence rule of
 * {@link PaymentsReceivedService}. Attention items are only things a person can
 * act on: a paid customer who never connected, confirmed money whose revenue was
 * never booked, and M-Pesa charges no payment matches. The Safaricom pull sweep is
 * summarised as one status; when Safaricom returns nothing at all (Pull API not
 * registered) it is reported as a reporting gap instead of flagging every payment.
 * <p>
 * Charges that match no payment carry no company, so they are shown only in the
 * all-companies (SYSADMIN) scope.
 */
@Service
@RequiredArgsConstructor
public class ReconciliationDayService {

    private final JdbcTemplate jdbcTemplate;
    private final ScopedQueryService scopedQueryService;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReconciliationDayResponse day(LocalDate date, String companyId) {
        String company = scopedQueryService.resolveRequestedCompanyScope(blankToNull(companyId));
        Timestamp from = Timestamp.valueOf(date.atStartOfDay());
        Timestamp to = Timestamp.valueOf(date.plusDays(1).atStartOfDay());

        Story.StoryBuilder story = jdbcTemplate.queryForObject(PaymentsReceivedService.PAYMENTS_CTE + """
                SELECT COALESCE(SUM(amount), 0) AS received,
                       COUNT(*) AS payments,
                       COUNT(DISTINCT RIGHT(REGEXP_REPLACE(phone, '[^0-9]', '', 'g'), 9)) AS customers,
                       COUNT(*) FILTER (WHERE connection = 'CONNECTED') AS connected,
                       COUNT(*) FILTER (WHERE connection = 'CONNECTING') AS connecting,
                       COUNT(*) FILTER (WHERE connection = 'NOT_CONNECTED') AS not_connected,
                       COUNT(*) FILTER (WHERE connection = 'COMPENSATED') AS compensated
                FROM payments
                WHERE occurred_at >= ? AND occurred_at < ?
                """, (rs, i) -> Story.builder()
                        .received(rs.getBigDecimal("received"))
                        .payments(rs.getLong("payments"))
                        .customers(rs.getLong("customers"))
                        .connected(rs.getLong("connected"))
                        .connecting(rs.getLong("connecting"))
                        .notConnected(rs.getLong("not_connected"))
                        .compensated(rs.getLong("compensated"))
                        .currency("KES"),
                company, null, null, from, to);

        List<AttentionItem> attention = new ArrayList<>();

        // 1. Paid, never connected -> issue a compensation voucher.
        attention.addAll(jdbcTemplate.query(PaymentsReceivedService.PAYMENTS_CTE + """
                SELECT * FROM payments
                WHERE connection = 'NOT_CONNECTED' AND occurred_at >= ? AND occurred_at < ?
                ORDER BY occurred_at
                """, (rs, i) -> AttentionItem.builder()
                        .kind("PAID_NOT_CONNECTED")
                        .action("ISSUE_VOUCHER")
                        .reason("Paid, but the router never reported this customer's device online.")
                        .occurredAt(ApiTime.fromEat(rs.getTimestamp("occurred_at")))
                        .paymentId(rs.getObject("payment_id", UUID.class))
                        .phone(rs.getString("phone"))
                        .mpesaReceipt(rs.getString("mpesa_receipt"))
                        .amount(rs.getBigDecimal("amount"))
                        .packageName(rs.getString("package_name"))
                        .routerName(rs.getString("router_name"))
                        .voucherCode(rs.getString("voucher_code"))
                        .build(),
                company, null, null, from, to));

        // 2. Money confirmed, revenue never booked (no 1110 posting).
        attention.addAll(jdbcTemplate.query("""
                SELECT tp.id, tp.datecreated AS occurred_at, tp.customer_number AS phone, tp.mpesa_receipt,
                       COALESCE(tp.amount, np.price) AS amount, np.package_name, nd.name AS router_name,
                       tp.voucher_code, tp.checkout_request_id, tp.company_id
                FROM trigger_payments tp
                LEFT JOIN net_packages np ON np.idxno = tp.package_id
                LEFT JOIN network_device nd ON nd.id = tp.router_id
                WHERE tp.issuccessfull
                  AND COALESCE(tp.status, '') NOT IN ('PENDING', 'PENDING_USER_PIN', 'INITIATING')
                  AND tp.datecreated >= ? AND tp.datecreated < ?
                  AND NOT EXISTS (SELECT 1 FROM account_postings ap
                                  WHERE ap.source_id = tp.id AND ap.account_code = '1110')
                  AND (CAST(? AS varchar) IS NULL OR tp.company_id = CAST(? AS varchar))
                ORDER BY tp.datecreated
                """, (rs, i) -> {
                    boolean noCompany = rs.getString("company_id") == null || rs.getString("company_id").isBlank();
                    return AttentionItem.builder()
                            .kind("LEDGER_NOT_POSTED")
                            .action(noCompany ? "ASSIGN_COMPANY" : "POST_TO_LEDGER")
                            .reason(noCompany
                                    ? "Money confirmed, but the payment has no company, so the ledger refused it. "
                                      + "Set its company, then post it."
                                    : "Money confirmed by M-Pesa, but the revenue was never booked in the ledger.")
                            .occurredAt(ApiTime.fromEat(rs.getTimestamp("occurred_at")))
                            .paymentId(rs.getObject("id", UUID.class))
                            .phone(rs.getString("phone"))
                            .mpesaReceipt(rs.getString("mpesa_receipt"))
                            .amount(rs.getBigDecimal("amount"))
                            .packageName(rs.getString("package_name"))
                            .routerName(rs.getString("router_name"))
                            .voucherCode(rs.getString("voucher_code"))
                            .checkoutRequestId(rs.getString("checkout_request_id"))
                            .build();
                }, from, to, company, company));

        // 3. Charged by M-Pesa, no payment matched (all-companies scope only).
        if (company == null) {
            attention.addAll(jdbcTemplate.query("""
                    SELECT o.received_at, o.checkout_request_id, o.result_desc
                    FROM orphaned_mpesa_callbacks o
                    WHERE o.result_code = 0 AND o.received_at >= ? AND o.received_at < ?
                    ORDER BY o.received_at
                    """, (rs, i) -> AttentionItem.builder()
                            .kind("CHARGED_NOT_RECORDED")
                            .action("INVESTIGATE")
                            .reason("M-Pesa confirmed a successful charge that matches no payment in IBS.")
                            .occurredAt(ApiTime.fromEat(rs.getTimestamp("received_at")))
                            .checkoutRequestId(rs.getString("checkout_request_id"))
                            .build(),
                    from, to));
            attention.addAll(jdbcTemplate.query("""
                    SELECT e.transaction_date, e.receipt_no, e.checkout_request_id, e.amount, e.phone_number, e.outcome
                    FROM mpesa_reconciliation_entry e
                    WHERE e.reconciliation_date = ? AND e.outcome IN ('UNMATCHED_IN_IBS', 'AMBIGUOUS')
                      AND NOT COALESCE(e.resolved, FALSE)
                    ORDER BY e.transaction_date
                    """, (rs, i) -> AttentionItem.builder()
                            .kind("CHARGED_NOT_RECORDED")
                            .action("INVESTIGATE")
                            .reason("AMBIGUOUS".equals(rs.getString("outcome"))
                                    ? "Safaricom's receipt matches both a hotspot and a PPPoE payment."
                                    : "Safaricom lists this receipt, but no IBS payment matches it.")
                            .occurredAt(ApiTime.fromEat(rs.getTimestamp("transaction_date")))
                            .phone(rs.getString("phone_number"))
                            .mpesaReceipt(rs.getString("receipt_no"))
                            .amount(rs.getBigDecimal("amount"))
                            .checkoutRequestId(rs.getString("checkout_request_id"))
                            .build(),
                    java.sql.Date.valueOf(date)));
        }

        Story built = story.needsAttention(attention.size()).build();
        return ReconciliationDayResponse.builder()
                .date(date)
                .companyId(company)
                .story(built)
                .attention(attention)
                .safaricomCheck(safaricomCheck(date, built.getPayments(), company))
                .generatedAt(Instant.now())
                .build();
    }

    private SafaricomCheck safaricomCheck(LocalDate date, long ibsPayments, String company) {
        boolean allCompanies = company == null;
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*) AS entries,
                       COUNT(*) FILTER (WHERE safaricom_exists) AS from_safaricom,
                       COUNT(*) FILTER (WHERE outcome IN ('UNMATCHED_IN_IBS', 'AMBIGUOUS')
                                         AND NOT COALESCE(resolved, FALSE)) AS differences,
                       MAX(COALESCE(updated_at, created_at)) AS last_run
                FROM mpesa_reconciliation_entry
                WHERE reconciliation_date = ?
                  AND (? IS NULL OR company_id = ?)
                """, (rs, i) -> {
                    long entries = rs.getLong("entries");
                    long fromSafaricom = rs.getLong("from_safaricom");
                    long differences = allCompanies ? rs.getLong("differences") : 0L;
                    String status;
                    String explanation;
                    if (entries == 0) {
                        status = "NOT_RUN";
                        explanation = "No Safaricom cross-check has run for this day yet. Run the sweep below.";
                    } else if (fromSafaricom == 0) {
                        status = "UNAVAILABLE";
                        explanation = "Safaricom returned no transactions for this day although IBS recorded "
                                + ibsPayments + " payment(s). The shortcode's Pull API is most likely not registered "
                                + "with Safaricom yet. This is a reporting gap, not missing money: every payment above "
                                + "was confirmed by M-Pesa's own callback.";
                    } else if (differences > 0) {
                        status = "DIFFERENCES";
                        explanation = differences + " Safaricom receipt(s) match no IBS payment. They are listed "
                                + "under Needs attention.";
                    } else {
                        status = "CONFIRMED";
                        explanation = "Safaricom's list matches the payments IBS recorded.";
                    }
                    return SafaricomCheck.builder()
                            .status(status)
                            .explanation(explanation)
                            .safaricomTransactions(fromSafaricom)
                            .ibsPayments(ibsPayments)
                            .differences(differences)
                            .lastRunAt(ApiTime.fromEat(rs.getTimestamp("last_run")))
                            .build();
                }, java.sql.Date.valueOf(date), company, company);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
