package com.ikonex.ibs_api.paymentintegration.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.customer.service.PppoeAccountNumbers;
import com.ikonex.ibs_api.paymentintegration.service.PaybillTransactionRegister;
import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import com.ikonex.ibs_api.platform.tenancy.PlatformWrite;
import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The paybill register on the M-Pesa reconciliation screen: every paybill payment C2B or the
 * Daraja Pull has seen, filterable, with the two things staff do with a line that needs review:
 * give it to the right PPPoE account (renews it like the payment would have), or mark it
 * handled (refunded, recorded by hand, ...).
 * <p>
 * Row security decides what a caller sees: a company its own lines; a system administrator on
 * "all companies" every line, including those of a shared paybill that match no account.
 * Reads use plain JDBC on the request's binding; writes go through the register's owner-rights
 * functions, and the renewal runs under the account's company ({@link CompanyWork}).
 * </p>
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/payments/paybill-transactions")
@RequiredArgsConstructor
@RequiresPermission(menu = "MENU-FINANCE-RECONCILIATION")
public class PaybillTransactionController {

    private static final int MAX_PAGE_SIZE = 200;

    private final JdbcTemplate jdbcTemplate;
    private final ScopedQueryService scopedQueryService;
    private final PaybillTransactionRegister register;
    private final PaymentService paymentService;
    private final CompanyWork companyWork;

    @GetMapping
    @RequiresPermission(menu = "MENU-FINANCE-RECONCILIATION", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public Map<String, Object> list(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String shortCode,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        int pageSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        int pageNo = Math.max(0, page);

        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        String company = scopedQueryService.resolveEffectiveCompanyScope(null);
        if (company != null && !company.isBlank()) {
            // a system administrator looking at one company sees that company's lines only
            where.append(" AND t.tenant_id = (SELECT c.id FROM companies c WHERE upper(c.code) = upper(?))");
            args.add(company);
        }
        if (from != null) {
            where.append(" AND COALESCE(t.paid_at, t.created_at) >= ?");
            args.add(Timestamp.valueOf(from.atStartOfDay()));
        }
        if (to != null) {
            where.append(" AND COALESCE(t.paid_at, t.created_at) < ?");
            args.add(Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
        }
        if (shortCode != null && !shortCode.isBlank()) {
            where.append(" AND t.short_code = ?");
            args.add(shortCode.trim());
        }
        if (q != null && !q.isBlank()) {
            PaybillTransactionRegister.appendSearch(where, args, q.trim());
        }

        String countsSql = "SELECT t.outcome, count(*) FROM paybill_transactions t" + where + " GROUP BY t.outcome";
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbcTemplate.query(countsSql, rs -> {
            counts.put(rs.getString(1), rs.getLong(2));
        }, args.toArray());

        if (outcome != null && !outcome.isBlank()) {
            where.append(" AND t.outcome = ?");
            args.add(outcome.trim().toUpperCase(java.util.Locale.ROOT));
        }
        Long total = jdbcTemplate.queryForObject("SELECT count(*) FROM paybill_transactions t" + where, Long.class, args.toArray());

        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((long) pageNo * pageSize);
        List<Map<String, Object>> items = jdbcTemplate.query("""
                SELECT t.*, c.code AS company_code, c.name AS company_name,
                       acc.username AS account_username,
                       NULLIF(u.full_name, '') AS customer_name,
                       u.idxno AS customer_idxno
                  FROM paybill_transactions t
                  LEFT JOIN companies c ON c.id = t.tenant_id
                  LEFT JOIN LATERAL (SELECT a.username, a.customer_idxno FROM pppoe_accounts a
                                      WHERE upper(a.account_number) = upper(t.account_number)
                                        AND a.tenant_id = t.tenant_id LIMIT 1) acc ON true
                  LEFT JOIN users u ON u.idxno = acc.customer_idxno
                """ + where + " ORDER BY COALESCE(t.paid_at, t.created_at) DESC, t.receipt_no LIMIT ? OFFSET ?",
                (rs, row) -> item(rs), pageArgs.toArray());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("total", total == null ? 0 : total);
        result.put("page", pageNo);
        result.put("size", pageSize);
        result.put("counts", counts);
        result.put("shortCodes", jdbcTemplate.queryForList(
                "SELECT DISTINCT t.short_code FROM paybill_transactions t WHERE t.short_code IS NOT NULL ORDER BY 1",
                String.class));
        return result;
    }

    /**
     * Gives a line that needs review to a PPPoE account: renews it exactly as if the payer had
     * typed that account number. The account's company must receive payments on the paybill
     * the money went to.
     */
    @PostMapping("/{id}/assign")
    @PlatformWrite("A line on a shared paybill has no company until it is assigned; the renewal itself runs under the account's company")
    @RequiresPermission(menu = "MENU-FINANCE-RECONCILIATION", action = Action.EDIT)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public Map<String, Object> assign(@PathVariable UUID id, @RequestBody AssignRequest request) {
        Map<String, Object> line = openLine(id);
        String accountNumber = PppoeAccountNumbers.normalize(request == null ? null : request.accountNumber());
        if (accountNumber == null || accountNumber.isBlank()) {
            throw new ApiException("Enter the account number to give this payment to.", HttpStatus.BAD_REQUEST);
        }
        String receipt = (String) line.get("receipt_no");
        String shortCode = (String) line.get("short_code");
        BigDecimal amount = (BigDecimal) line.get("amount");
        if (amount == null || amount.signum() <= 0) {
            throw new ApiException("This payment has no amount; mark it handled instead.", HttpStatus.CONFLICT);
        }
        UUID owner = register.accountOwner(accountNumber, shortCode);
        UUID callerCompany = callerCompany();
        if (owner == null || (callerCompany != null && !callerCompany.equals(owner))) {
            throw new ApiException("No account " + accountNumber + " receives payments on paybill " + shortCode + ".",
                    HttpStatus.CONFLICT);
        }
        String actor = SecurityUtils.getCurrentUsername();
        PaymentService.AccountNumberOutcome settled = companyWork.callUnder(owner, "paybill-register:assign", () ->
                paymentService.settleByAccountNumber(accountNumber, receipt, amount, (String) line.get("phone"), "M-Pesa Paybill"));
        switch (settled) {
            case RENEWED, ALREADY_SETTLED -> {
                register.decide(receipt, PaybillTransactionRegister.RENEWED, null, owner, actor,
                        request.note(), accountNumber);
                log.info("[PAYBILL-REGISTER] {} assigned receipt {} to {}: {}", actor, receipt, accountNumber, settled);
                return Map.of("receiptNo", receipt, "outcome", PaybillTransactionRegister.RENEWED,
                        "accountNumber", accountNumber);
            }
            case NO_PACKAGE -> throw new ApiException(accountNumber + " has no package to renew. Assign a package first, "
                    + "then try again.", HttpStatus.CONFLICT);
            case UNDERPAID -> throw new ApiException("KES " + amount.toPlainString() + " is less than the package price of "
                    + accountNumber + ". Record a manual payment for the customer and mark this line handled.",
                    HttpStatus.CONFLICT);
            default -> throw new ApiException("No account " + accountNumber + " receives payments on paybill "
                    + shortCode + ".", HttpStatus.CONFLICT);
        }
    }

    /** Closes a line that needs review without renewing anything (refunded, recorded by hand, ...). */
    @PostMapping("/{id}/handled")
    @PlatformWrite("A line on a shared paybill has no company; closing it changes no company's records")
    @RequiresPermission(menu = "MENU-FINANCE-RECONCILIATION", action = Action.EDIT)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public Map<String, Object> handled(@PathVariable UUID id, @RequestBody HandledRequest request) {
        Map<String, Object> line = openLine(id);
        String note = request == null ? null : request.note();
        if (note == null || note.isBlank()) {
            throw new ApiException("Say what was done with this payment.", HttpStatus.BAD_REQUEST);
        }
        String receipt = (String) line.get("receipt_no");
        register.decide(receipt, PaybillTransactionRegister.HANDLED, null, (UUID) line.get("tenant_id"),
                SecurityUtils.getCurrentUsername(), note.trim(), null);
        return Map.of("receiptNo", receipt, "outcome", PaybillTransactionRegister.HANDLED);
    }

    public record AssignRequest(String accountNumber, String note) {
    }

    public record HandledRequest(String note) {
    }

    // ----------------------------------------------------------------

    /** The line, if the caller can see it and it still needs review. */
    private Map<String, Object> openLine(UUID id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT receipt_no, short_code, amount, phone, outcome, tenant_id FROM paybill_transactions WHERE id = ?", id);
        if (rows.isEmpty()) {
            throw new ApiException("Payment not found", HttpStatus.NOT_FOUND);
        }
        Map<String, Object> line = rows.get(0);
        String outcome = (String) line.get("outcome");
        if (!PaybillTransactionRegister.NEEDS_REVIEW.equals(outcome) && !"NEW".equals(outcome)) {
            throw new ApiException("This payment is already settled (" + outcome + ").", HttpStatus.CONFLICT);
        }
        return line;
    }

    /** The company the caller is working in; null on "all companies" (system administrators). */
    private static UUID callerCompany() {
        return TenantContext.current()
                .filter(b -> b.scope() == TenantContext.Scope.TENANT)
                .map(TenantContext.Binding::tenantId)
                .orElse(null);
    }

    private static Map<String, Object> item(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getObject("id", UUID.class));
        m.put("receiptNo", rs.getString("receipt_no"));
        m.put("shortCode", rs.getString("short_code"));
        m.put("amount", rs.getBigDecimal("amount"));
        m.put("billRef", rs.getString("bill_ref"));
        m.put("accountNumber", rs.getString("account_number"));
        m.put("payer", PaybillTransactionRegister.payerOf(rs.getString("phone"), rs.getString("msisdn")));
        m.put("firstName", rs.getString("first_name"));
        m.put("paidAt", time(rs.getTimestamp("paid_at")));
        m.put("viaC2b", rs.getBoolean("via_c2b"));
        m.put("viaPull", rs.getBoolean("via_pull"));
        m.put("outcome", rs.getString("outcome"));
        m.put("outcomeReason", rs.getString("outcome_reason"));
        m.put("handledBy", rs.getString("handled_by"));
        m.put("handledAt", time(rs.getTimestamp("handled_at")));
        m.put("note", rs.getString("note"));
        m.put("companyCode", rs.getString("company_code"));
        m.put("companyName", rs.getString("company_name"));
        m.put("accountUsername", rs.getString("account_username"));
        m.put("customerName", rs.getString("customer_name"));
        long idxno = rs.getLong("customer_idxno");
        m.put("customerIdxno", rs.wasNull() ? null : idxno);
        m.put("createdAt", time(rs.getTimestamp("created_at")));
        return m;
    }

    private static LocalDateTime time(Timestamp ts) {
        return ts == null ? null : ts.toLocalDateTime();
    }
}
