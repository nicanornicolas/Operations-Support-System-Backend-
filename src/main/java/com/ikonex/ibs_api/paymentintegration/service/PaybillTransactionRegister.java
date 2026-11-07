package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.service.PaymentService.AccountNumberOutcome;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * The register of paybill payments (table {@code paybill_transactions}, owner decision
 * 2026-11-06): one line per M-Pesa receipt, written by the C2B confirmation and by the hourly
 * Daraja Pull, so staff can find any payment a customer says they made.
 * <p>
 * Every write goes through owner-rights database functions (V2026110601): a line often learns
 * its company after it is stored, and row security lets platform scope change no company's
 * row. Writing to the register never stops a payment being settled: failures are logged.
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaybillTransactionRegister {

    public static final String SOURCE_C2B = "C2B";
    public static final String SOURCE_PULL = "PULL";

    public static final String RENEWED = "RENEWED";
    public static final String RECORDED = "RECORDED";
    public static final String PLATFORM_FEE = "PLATFORM_FEE";
    public static final String NEEDS_REVIEW = "NEEDS_REVIEW";
    public static final String HANDLED = "HANDLED";

    /** Why a line needs review. */
    public static final String REASON_NO_ACCOUNT_NUMBER = "NO_ACCOUNT_NUMBER";
    public static final String REASON_UNKNOWN_ACCOUNT = "UNKNOWN_ACCOUNT";
    public static final String REASON_NO_PACKAGE = "NO_PACKAGE";
    public static final String REASON_UNDERPAID = "UNDERPAID";
    public static final String REASON_FAILED = "FAILED";
    /** A prompt IBS sent was paid (Safaricom has the payment) but IBS never recorded it. */
    public static final String REASON_PROMPT_NOT_SETTLED = "PROMPT_NOT_SETTLED";

    private static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");
    private static final DateTimeFormatter C2B_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter DARAJA_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbcTemplate;

    /** One sighting of a receipt, as Safaricom described it. */
    public record Line(String receipt, String shortCode, BigDecimal amount, String billRef, String accountNumber,
                       String msisdn, String firstName, LocalDateTime paidAt, String source, String rawJson) {
    }

    /** Stores (or completes) the line. Never throws. */
    public void record(Line line) {
        if (line == null || line.receipt() == null || line.receipt().isBlank()) {
            return;
        }
        try {
            jdbcTemplate.queryForObject(
                    "SELECT app.paybill_transaction_record(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))",
                    UUID.class,
                    line.receipt(), line.shortCode(), line.amount(), line.billRef(), line.accountNumber(),
                    line.msisdn(), plainPhone(line.msisdn()), line.firstName(), line.paidAt(), line.source(),
                    line.rawJson());
        } catch (RuntimeException ex) {
            log.error("[PAYBILL-REGISTER] receipt {} not stored: {}", line.receipt(), ex.getMessage(), ex);
        }
    }

    /**
     * Sets what became of a receipt and which company sees it ({@code tenant} null = system
     * administrators only). Lines already final are left alone. Never throws.
     *
     * @return the outcome the line has afterwards, or null when unknown
     */
    public String outcome(String receipt, String outcome, String reason, UUID tenant) {
        return decide(receipt, outcome, reason, tenant, null, null, null);
    }

    /**
     * A staff decision on a line: the same, with who made it, why, and the account it was
     * assigned to (null to keep what the payer typed).
     */
    public String decide(String receipt, String outcome, String reason, UUID tenant, String actor, String note,
                         String accountNumber) {
        if (receipt == null || receipt.isBlank()) {
            return null;
        }
        try {
            return jdbcTemplate.queryForObject("SELECT app.paybill_transaction_outcome(?, ?, ?, ?, ?, ?, ?)",
                    String.class, receipt, outcome, reason, tenant, actor, note, accountNumber);
        } catch (RuntimeException ex) {
            log.error("[PAYBILL-REGISTER] outcome {} for receipt {} not stored: {}", outcome, receipt, ex.getMessage(), ex);
            return null;
        }
    }

    /** The company of the account with this number, if it receives payments on this short code. */
    public UUID accountOwner(String accountNumber, String shortCode) {
        if (accountNumber == null || accountNumber.isBlank() || shortCode == null || shortCode.isBlank()) {
            return null;
        }
        return jdbcTemplate.queryForObject("SELECT app.paybill_account_owner(?, ?)", UUID.class, accountNumber, shortCode);
    }

    /** The one company holding this short code on its own; null when shared or unknown. */
    public UUID soleOwner(String shortCode) {
        if (shortCode == null || shortCode.isBlank()) {
            return null;
        }
        return jdbcTemplate.queryForObject("SELECT app.paybill_sole_owner(?)", UUID.class, shortCode);
    }

    /** Deletes lines stored more than {@code days} ago. */
    public int purge(int days) {
        Integer deleted = jdbcTemplate.queryForObject("SELECT app.paybill_transactions_purge(?)", Integer.class, days);
        return deleted == null ? 0 : deleted;
    }

    /** The register's outcome for what the account-number settlement answered. */
    public static String outcomeOf(AccountNumberOutcome settled) {
        if (settled == null) {
            return NEEDS_REVIEW;
        }
        return switch (settled) {
            case RENEWED, ALREADY_SETTLED -> RENEWED;
            default -> NEEDS_REVIEW;
        };
    }

    /** Why the settlement left it for staff; null when it did not. */
    public static String reasonOf(AccountNumberOutcome settled) {
        if (settled == null) {
            return REASON_FAILED;
        }
        return switch (settled) {
            case RENEWED, ALREADY_SETTLED -> null;
            case NO_PACKAGE -> REASON_NO_PACKAGE;
            case UNDERPAID -> REASON_UNDERPAID;
            case UNKNOWN_ACCOUNT -> REASON_UNKNOWN_ACCOUNT;
        };
    }

    /**
     * The account reference of a prompt IBS sent (hotspot IBS_HOTSPOT_n / IBS_WIFI, PPPoE
     * IBS_PPPOE_..., TV TV-...). Safaricom reports such payments by C2B and in the Pull like any
     * paybill payment; they are settled by the prompt's own callback, not by account number.
     */
    public static boolean isPromptReference(String billRef) {
        if (billRef == null) {
            return false;
        }
        String ref = billRef.trim().toUpperCase(java.util.Locale.ROOT);
        return ref.startsWith("IBS_") || ref.startsWith("TV-");
    }

    /** 2547..., when Safaricom sent the payer's number in plain; null when masked or hashed. */
    public static String plainPhone(String msisdn) {
        if (msisdn == null || msisdn.contains("*") || msisdn.length() > 15) {
            return null;
        }
        return PhoneUtil.toKenyanMobile(msisdn);
    }

    /**
     * What Safaricom's C2B v2 sends instead of the number: the SHA-256 of 2547..., in hex.
     * Lower case, for comparison with {@code lower(msisdn)}.
     */
    public static String hashedPhone(String phone) {
        String plain = PhoneUtil.toKenyanMobile(phone);
        if (plain == null) {
            return null;
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(plain.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /**
     * A payment time as Safaricom writes it, in Nairobi time: C2B {@code 20261106134512}, the
     * Pull's {@code 2026-11-06 13:45:12} or an ISO time with a zone ({@code 2026-11-06T10:45:12Z}).
     */
    public static LocalDateTime parseTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.trim();
        try {
            if (v.matches("\\d{14}")) {
                return LocalDateTime.parse(v, C2B_TIME);
            }
            if (v.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")) {
                return LocalDateTime.parse(v, DARAJA_TIME);
            }
            if (v.endsWith("Z") || v.matches(".*[+-]\\d{2}:\\d{2}$")) {
                return OffsetDateTime.parse(v).atZoneSameInstant(NAIROBI).toLocalDateTime();
            }
            return LocalDateTime.parse(v);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /**
     * Search condition on {@code paybill_transactions t}: receipt, account number (typed or normalised) or payer. A phone number also matches the
     * forms M-Pesa hides it in: the SHA-256 of 2547... (C2B v2) and a masked 2547*****126.
     */
    public static void appendSearch(StringBuilder where, List<Object> args, String q) {
        String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        where.append(" AND (t.receipt_no ILIKE ? OR t.bill_ref ILIKE ? OR t.account_number ILIKE ?");
        args.add(like);
        args.add(like);
        args.add(like);
        String normalisedAccount = com.ikonex.ibs_api.customer.service.PppoeAccountNumbers.normalize(q);
        if (normalisedAccount != null && !normalisedAccount.isBlank()) {
            where.append(" OR upper(t.account_number) = upper(?)");
            args.add(normalisedAccount);
        }
        String digits = q.replaceAll("[^0-9]", "");
        String phone = digits.length() >= 9 ? PhoneUtil.toKenyanMobile(digits) : null;
        if (phone != null) {
            where.append(" OR t.phone = ? OR lower(t.msisdn) = ? OR (t.msisdn LIKE '%*%' AND ? LIKE replace(t.msisdn, '*', '_'))");
            args.add(phone);
            args.add(hashedPhone(phone));
            args.add(phone);
        }
        where.append(')');
    }

    /** What to show for the payer: the number, the masked form, or that M-Pesa hid it. */
    public static String payerOf(String phone, String msisdn) {
        if (phone != null) {
            return phone;
        }
        if (msisdn == null || msisdn.isBlank()) {
            return null;
        }
        return msisdn.contains("*") || msisdn.length() <= 15 ? msisdn : "Hidden by M-Pesa";
    }

}
