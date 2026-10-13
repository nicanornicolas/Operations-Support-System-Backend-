package com.ikonex.ibs_api.domain.platformfee;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.paymentintegration.config.MpesaConfig;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushQueryResponseDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Collecting the system fee: the account it is paid into, the "Pay now" M-Pesa prompt, and
 * recording the payment once Safaricom confirms it.
 * <p>
 * The prompt is sent to the platform's receiving account, not the paying company's own paybill,
 * and Safaricom answers on a callback address of its own, so the money never enters a company's
 * sales. A confirmed payment is written to the fee register under the paying company; from there
 * the standing and both ledgers follow as for a payment an administrator records by hand.
 * </p>
 * Who may pay: the investor for their own agreement, a company admin for the company's own
 * agreement, a system administrator for any.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformFeeCollectionService {

    public static final String CALLBACK_PATH = "/api/v1/platform-fees/mpesa/callback";

    static final String SETTING_RECEIVING_ACCOUNT = "fees.receiving-account-id";
    static final String PENDING = "PENDING";
    static final String PAID = "PAID";
    static final String FAILED = "FAILED";
    static final String UNCONFIRMED = "UNCONFIRMED";

    /** Safaricom's "we are still working on it": not an answer. */
    private static final int STILL_PROCESSING = 4999;
    private static final BigDecimal MPESA_LIMIT = new BigDecimal("250000");
    private static final ZoneId EAT = ZoneId.of("Africa/Nairobi");

    private final JdbcTemplate jdbc;
    private final CompanyWork companyWork;
    private final MpesaService mpesaService;
    private final MpesaConfig mpesaConfig;
    private final PlatformFeeService fees;
    private final PlatformTransactionManager transactionManager;
    private final TenantRegistry tenantRegistry;
    private final CompanyAssignment companyAssignment;
    private final AuditLogService auditLogService;

    /** Where Safaricom answers a fee prompt. Empty = the same host as the sales callback. */
    @Value("${platform.fees.callback-url:}")
    private String callbackUrlSetting;

    @Value("${platform.fees.prompt-resend-block-seconds:75}")
    private int resendBlockSeconds;

    /** A prompt with no answer after this long is shown as unconfirmed; it is still checked for a day. */
    @Value("${platform.fees.prompt-unconfirmed-after-minutes:10}")
    private int unconfirmedAfterMinutes;

    /** What the paying side is shown: where the fee goes and whether a prompt can be sent. */
    public record ReceivingAccount(String accountType, String shortCode, String accountReference,
                                   boolean promptAvailable) { }

    public record Candidate(UUID paymentAccountId, String accountType, String shortCode, String accountReference,
                            String companyCode, String companyName, boolean current) { }

    public record PayNow(UUID agreementId, BigDecimal amount, String phone) { }

    public record PromptStatus(UUID id, UUID agreementId, String agreementCode, BigDecimal amount, String phone,
                               String status, String message, String receipt, LocalDateTime createdAt) { }

    private record Agreement(UUID id, String code, UUID tenantId, UUID investorId, String kind, String status) { }

    private record Prompt(UUID id, UUID tenantId, UUID investorId, UUID agreementId, String agreementCode,
                          BigDecimal amount, String phone, UUID paymentAccountId, String checkoutRequestId,
                          String status, Integer resultCode, String resultDescription, String receipt,
                          String requestedBy, LocalDateTime createdAt) { }

    // ------------------------------------------------------------------ receiving account

    public Optional<ReceivingAccount> receivingAccount() {
        return currentAccount().map(a -> new ReceivingAccount(a.getAccountType().name(), a.getShortCode(),
                a.getAccountReference(), a.getAccountType() != PaymentAccountType.BANK));
    }

    /** Every active payment account of every company, the platform's own included. */
    public List<Candidate> candidates() {
        requirePlatformAdmin();
        return companyWork.callUnder(null, "platform-fee:receiving-account", () -> {
            UUID current = settingId();
            return jdbc.query("SELECT pa.id, pa.account_type, pa.short_code, pa.account_reference, c.code, c.name "
                            + "FROM payment_accounts pa JOIN companies c ON c.id = pa.company_id "
                            + "WHERE pa.is_active ORDER BY (c.entity_type = 'PLATFORM_ENTITY') DESC, c.name, pa.account_type",
                    (rs, n) -> new Candidate(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6),
                            rs.getObject(1, UUID.class).equals(current)));
        });
    }

    public Candidate chooseReceivingAccount(UUID paymentAccountId) {
        requirePlatformAdmin();
        if (paymentAccountId == null) {
            throw new ApiException("Choose the payment account the system fee is paid into.", HttpStatus.BAD_REQUEST);
        }
        String user = SecurityUtils.getCurrentUsername();
        Candidate chosen = companyWork.callUnder(null, "platform-fee:receiving-account", () -> {
            Integer active = jdbc.queryForObject("SELECT count(*) FROM payment_accounts WHERE id = ? AND is_active",
                    Integer.class, paymentAccountId);
            if (active == null || active == 0) {
                throw new ApiException("That payment account does not exist or is switched off.", HttpStatus.NOT_FOUND);
            }
            // platform scope: the only binding allowed to write this table
            jdbc.update("INSERT INTO platform_settings (key, value, updated_by, updated_at) VALUES (?, ?, ?, now()) "
                            + "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_by = EXCLUDED.updated_by, "
                            + "updated_at = now()", SETTING_RECEIVING_ACCOUNT, paymentAccountId.toString(), user);
            return candidates().stream().filter(Candidate::current).findFirst().orElseThrow();
        });
        auditLogService.log(user, "FINANCE", "System fees", "UPDATE", "System fee receiving account set to "
                + chosen.accountType() + " " + chosen.shortCode() + " (" + chosen.companyName() + ")", "PLATFORM_FEE", true);
        return chosen;
    }

    // ------------------------------------------------------------------ pay now

    public PromptStatus payNow(PayNow request) {
        if (request == null || request.agreementId() == null) {
            throw new ApiException("Name the agreement being paid.", HttpStatus.BAD_REQUEST);
        }
        Agreement agreement = requirePayable(request.agreementId());
        String phone = PhoneUtil.toKenyanMobile(request.phone());
        if (phone == null) {
            throw new ApiException("Enter a Safaricom number such as 0712345678.", HttpStatus.BAD_REQUEST);
        }
        PaymentAccount account = currentAccount().orElseThrow(() -> new ApiException(
                "The platform has not set up the account the system fee is paid into yet. Ask the platform administrator.",
                HttpStatus.CONFLICT));
        if (account.getAccountType() == PaymentAccountType.BANK) {
            throw new ApiException("The system fee is paid by bank transfer to account " + account.getShortCode()
                    + "; an M-Pesa prompt cannot be sent. Give the bank reference to the platform administrator.",
                    HttpStatus.CONFLICT);
        }
        String user = SecurityUtils.getCurrentUsername();
        BigDecimal owed = companyWork.callUnder(null, "platform-fee:pay-now",
                () -> fees.standing(agreement.id(), LocalDate.now(EAT)).balance());
        if (owed.signum() <= 0) {
            throw new ApiException("Nothing is owed on this agreement.", HttpStatus.CONFLICT);
        }
        // M-Pesa takes whole shillings; the odd cents round up and stay as credit on the agreement
        BigDecimal most = owed.setScale(0, RoundingMode.CEILING);
        BigDecimal amount = request.amount() == null ? most : request.amount().setScale(0, RoundingMode.CEILING);
        if (amount.signum() <= 0 || amount.compareTo(most) > 0) {
            throw new ApiException("Pay between KSh 1 and KSh " + most.toPlainString() + ", which is what is owed.",
                    HttpStatus.BAD_REQUEST);
        }
        if (amount.compareTo(MPESA_LIMIT) > 0) {
            throw new ApiException("M-Pesa takes at most KSh 250,000 in one payment. Pay in parts.", HttpStatus.BAD_REQUEST);
        }

        UUID id = companyWork.callUnder(agreement.tenantId(), "platform-fee:pay-now", () -> {
            Integer open = jdbc.queryForObject("SELECT count(*) FROM platform_fee_payment_requests WHERE agreement_id = ? "
                            + "AND status = 'PENDING' AND created_at > now() - make_interval(secs => ?)",
                    Integer.class, agreement.id(), resendBlockSeconds);
            if (open != null && open > 0) {
                throw new ApiException("A prompt was sent a moment ago. Check the phone, or wait a minute and try again.",
                        HttpStatus.CONFLICT);
            }
            return jdbc.queryForObject("INSERT INTO platform_fee_payment_requests (tenant_id, investor_id, agreement_id, "
                            + "amount, phone, payment_account_id, short_code, requested_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                            + "RETURNING id", UUID.class, agreement.tenantId(), agreement.investorId(), agreement.id(),
                    amount, phone, account.getId(), account.getShortCode(), user);
        });

        send(id, agreement, account, phone, amount);
        return status(id);
    }

    /** Sends the prompt and writes down how far it got. Never leaves the row without an outcome. */
    private void send(UUID id, Agreement agreement, PaymentAccount account, String phone, BigDecimal amount) {
        MpesaService.PreparedStkPush prepared;
        try {
            prepared = mpesaService.prepareStkPushForAccount(account, phone, amount.toPlainString(), agreement.code(),
                    "System fee", callbackUrl());
        } catch (RuntimeException e) {
            // nothing left this server: no prompt was sent
            log.error("PLATFORM_FEE_PROMPT could not be prepared for {}: {}", agreement.code(), e.getMessage());
            close(agreement.tenantId(), id, FAILED, null, "The prompt could not be sent: M-Pesa is not answering for the "
                    + "receiving account. Nothing was charged.");
            return;
        }
        try {
            StkPushResponseDto answer = mpesaService.sendStkPush(prepared);
            if (answer != null && "0".equals(answer.getResponseCode()) && answer.getCheckoutRequestID() != null) {
                companyWork.runUnder(agreement.tenantId(), "platform-fee:pay-now", () -> jdbc.update(
                        "UPDATE platform_fee_payment_requests SET checkout_request_id = ?, merchant_request_id = ? WHERE id = ?",
                        answer.getCheckoutRequestID(), answer.getMerchantRequestID(), id));
                return;
            }
            close(agreement.tenantId(), id, FAILED, null, "M-Pesa did not accept the prompt"
                    + (answer != null && answer.getResponseDescription() != null ? ": " + answer.getResponseDescription() : "")
                    + ". Nothing was charged.");
        } catch (MpesaService.StkPushHttpException e) {
            log.error("PLATFORM_FEE_PROMPT refused for {}: {}", agreement.code(), e.getMessage());
            if (e.isDefinitiveRejection()) {
                close(agreement.tenantId(), id, FAILED, null, "M-Pesa refused the prompt. Nothing was charged.");
            } else {
                close(agreement.tenantId(), id, UNCONFIRMED, null, noAnswerMessage());
            }
        } catch (RuntimeException e) {
            // a timeout or a broken connection: the prompt may be on the phone
            log.error("PLATFORM_FEE_PROMPT outcome unknown for {}: {}", agreement.code(), e.getMessage());
            close(agreement.tenantId(), id, UNCONFIRMED, null, noAnswerMessage());
        }
    }

    private static String noAnswerMessage() {
        return "M-Pesa did not answer, so it is not known whether a prompt reached the phone. If one did and you paid, "
                + "give the M-Pesa code to the platform administrator.";
    }

    public PromptStatus status(UUID id) {
        Prompt prompt = find("r.id = ?", id).orElseThrow(() -> new ApiException("Payment not found", HttpStatus.NOT_FOUND));
        requirePayable(prompt.agreementId());
        return new PromptStatus(prompt.id(), prompt.agreementId(), prompt.agreementCode(), prompt.amount(), prompt.phone(),
                prompt.status(), message(prompt), prompt.receipt(), prompt.createdAt());
    }

    // ------------------------------------------------------------------ Safaricom's answer

    /** The callback. An unknown or malformed one is logged and dropped: Safaricom is always answered OK. */
    public void handleCallback(MpesaCallbackDto callback) {
        MpesaCallbackDto.StkCallback stk = callback == null || callback.getBody() == null ? null
                : callback.getBody().getStkCallback();
        if (stk == null || stk.getCheckoutRequestID() == null || stk.getResultCode() == null) {
            log.warn("PLATFORM_FEE_CALLBACK ignored: no checkout id or result");
            return;
        }
        Prompt prompt = find("r.checkout_request_id = ?", stk.getCheckoutRequestID()).orElse(null);
        if (prompt == null) {
            log.error("PLATFORM_FEE_CALLBACK for unknown prompt {} (result {}): nothing recorded", stk.getCheckoutRequestID(),
                    stk.getResultCode());
            return;
        }
        String receipt = null;
        BigDecimal paid = null;
        if (stk.getCallbackMetadata() != null && stk.getCallbackMetadata().getItem() != null) {
            for (MpesaCallbackDto.CallbackItem item : stk.getCallbackMetadata().getItem()) {
                if (item.getValue() == null) {
                    continue;
                }
                if ("MpesaReceiptNumber".equals(item.getName())) {
                    receipt = item.getValue().toString().trim();
                } else if ("Amount".equals(item.getName())) {
                    try {
                        paid = new BigDecimal(item.getValue().toString());
                    } catch (NumberFormatException ignored) {
                        // the amount asked for stands
                    }
                }
            }
        }
        settle(prompt, stk.getResultCode(), stk.getResultDesc(), receipt, paid);
    }

    /**
     * Looks up prompts Safaricom has not answered. A lost callback must not leave a paid fee
     * unrecorded; "still being processed" and a failed lookup are not answers and change nothing.
     */
    @Scheduled(fixedDelayString = "${platform.fees.prompt-check-interval-ms:30000}",
            initialDelayString = "${platform.fees.prompt-check-initial-delay-ms:90000}")
    public void checkUnanswered() {
        List<Prompt> open;
        try {
            open = companyWork.callUnder(null, "job:platform-fee-prompts", () -> jdbc.query(PROMPT_SELECT
                    + "WHERE r.checkout_request_id IS NOT NULL AND r.created_at < now() - interval '45 seconds' AND ("
                    + "r.status = 'PENDING' OR (r.status = 'UNCONFIRMED' AND r.created_at > now() - interval '24 hours' "
                    + "AND COALESCE(r.last_checked_at, r.created_at) < now() - interval '10 minutes')) "
                    + "ORDER BY r.created_at LIMIT 50", PlatformFeeCollectionService::prompt));
        } catch (RuntimeException e) {
            log.error("PLATFORM_FEE_PROMPT check could not read the open prompts: {}", e.getMessage());
            return;
        }
        for (Prompt prompt : open) {
            try {
                check(prompt);
            } catch (RuntimeException e) {
                log.error("PLATFORM_FEE_PROMPT check failed for {}: {}", prompt.checkoutRequestId(), e.getMessage());
            }
        }
    }

    private void check(Prompt prompt) {
        Integer result = null;
        String description = null;
        PaymentAccount account = account(prompt.paymentAccountId()).orElse(null);
        if (account != null) {
            try {
                StkPushQueryResponseDto answer = mpesaService.queryStkPushForAccount(account, prompt.checkoutRequestId());
                result = answer.getResultCode();
                description = answer.getResultDesc();
            } catch (RuntimeException e) {
                // Safaricom answers "being processed" with an error: not an outcome
                log.info("PLATFORM_FEE_PROMPT {} not answered yet: {}", prompt.checkoutRequestId(), e.getMessage());
            }
        }
        if (result != null && result != STILL_PROCESSING) {
            settle(prompt, result, description, null, null);
            return;
        }
        boolean giveUp = PENDING.equals(prompt.status())
                && prompt.createdAt().isBefore(LocalDateTime.now(EAT).minusMinutes(unconfirmedAfterMinutes));
        companyWork.runUnder(prompt.tenantId(), "job:platform-fee-prompts", () -> jdbc.update(
                "UPDATE platform_fee_payment_requests SET last_checked_at = now(), status = CASE WHEN ? AND status = 'PENDING' "
                        + "THEN 'UNCONFIRMED' ELSE status END WHERE id = ?", giveUp, prompt.id()));
    }

    /**
     * One answer, from the callback or from a lookup. Money Safaricom confirms is recorded whatever
     * the prompt was showing before, and only once; a failure only closes a prompt still open.
     */
    private void settle(Prompt prompt, int resultCode, String description, String receipt, BigDecimal paid) {
        companyWork.runUnder(prompt.tenantId(), "platform-fee:settle", () ->
                new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                    if (resultCode != 0) {
                        jdbc.update("UPDATE platform_fee_payment_requests SET status = 'FAILED', result_code = ?, "
                                        + "result_description = ?, completed_at = now() WHERE id = ? "
                                        + "AND status IN ('PENDING', 'UNCONFIRMED')", resultCode, description, prompt.id());
                        return;
                    }
                    int claimed = jdbc.update("UPDATE platform_fee_payment_requests SET status = 'PAID', result_code = 0, "
                                    + "result_description = ?, receipt = ?, completed_at = now() WHERE id = ? AND status <> 'PAID'",
                            description, receipt, prompt.id());
                    if (claimed == 0) {
                        // already recorded from a lookup; keep the receipt the callback brought
                        if (receipt != null) {
                            jdbc.update("UPDATE platform_fee_payment_requests SET receipt = ? WHERE id = ? AND receipt IS NULL",
                                    receipt, prompt.id());
                        }
                        return;
                    }
                    String reference = receipt != null ? receipt : prompt.checkoutRequestId();
                    String notes = "Paid by M-Pesa prompt to " + prompt.phone() + ", asked for by " + prompt.requestedBy()
                            + (receipt != null ? "" : ". Confirmed by a status check; Safaricom gave no receipt number, "
                            + "so the reference is the prompt's own id");
                    boolean recorded = fees.recordConfirmedPayment(new PlatformFeeService.PaymentRequest(prompt.agreementId(),
                            paid != null && paid.signum() > 0 ? paid : prompt.amount(), reference, "MPESA", notes), "mpesa-prompt");
                    log.info("PLATFORM_FEE_PAID agreement={} amount={} reference={} recorded={}", prompt.agreementCode(),
                            prompt.amount(), reference, recorded);
                }));
    }

    private void close(UUID tenantId, UUID id, String status, Integer resultCode, String description) {
        companyWork.runUnder(tenantId, "platform-fee:pay-now", () -> jdbc.update(
                "UPDATE platform_fee_payment_requests SET status = ?, result_code = ?, result_description = ?, "
                        + "completed_at = now() WHERE id = ? AND status = 'PENDING'", status, resultCode, description, id));
    }

    // ------------------------------------------------------------------ who may pay

    /**
     * The agreement, if the caller is the one who pays it. An agreement the caller cannot see at
     * all is "not found"; one they can see but do not pay is refused with the reason.
     */
    private Agreement requirePayable(UUID agreementId) {
        UserPrincipal caller = SecurityUtils.getCurrentUser();
        if (caller == null) {
            throw new ApiException("Not authenticated.", HttpStatus.UNAUTHORIZED);
        }
        Agreement agreement = companyWork.callUnder(null, "platform-fee:pay-now", () -> jdbc.query(
                "SELECT id, agreement_code, tenant_id, investor_id, kind, status FROM investor_agreements WHERE id = ?",
                rs -> rs.next() ? new Agreement(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                        rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6)) : null, agreementId));
        ApiException notFound = new ApiException("Agreement not found", HttpStatus.NOT_FOUND);
        if (agreement == null) {
            throw notFound;
        }
        if (SecurityUtils.isPlatformAdmin(caller)) {
            return agreement;
        }
        boolean companyAgreement = "COMPANY".equals(agreement.kind());
        if (caller.getInvestorScope() != null) {
            if (!caller.getInvestorScope().equals(agreement.investorId()) || companyAgreement) {
                throw notFound;
            }
            return agreement;
        }
        UUID ownCompany = tenantRegistry.getId(companyAssignment.resolveForNewRecord(null));
        if (ownCompany == null || !ownCompany.equals(agreement.tenantId())) {
            throw notFound;
        }
        String role = caller.getRole() == null ? "" : caller.getRole().trim().toUpperCase();
        if (!com.ikonex.ibs_api.security.Roles.CODE_COMPANY_ADMIN.equals(role.startsWith("ROLE_") ? role.substring(5) : role)) {
            throw new ApiException("Only the company admin pays the system fee.", HttpStatus.FORBIDDEN);
        }
        if (!companyAgreement) {
            throw new ApiException("This agreement is paid by its investor, from the investor's own account.",
                    HttpStatus.FORBIDDEN);
        }
        return agreement;
    }

    private void requirePlatformAdmin() {
        if (!SecurityUtils.isPlatformAdmin()) {
            throw new ApiException("Only a system administrator may do this.", HttpStatus.FORBIDDEN);
        }
    }

    // ------------------------------------------------------------------ reading

    private static final String PROMPT_SELECT = "SELECT r.id, r.tenant_id, r.investor_id, r.agreement_id, a.agreement_code, "
            + "r.amount, r.phone, r.payment_account_id, r.checkout_request_id, r.status, r.result_code, "
            + "r.result_description, r.receipt, r.requested_by, r.created_at "
            + "FROM platform_fee_payment_requests r JOIN investor_agreements a ON a.id = r.agreement_id ";

    private Optional<Prompt> find(String where, Object key) {
        return companyWork.callUnder(null, "platform-fee:prompt", () -> jdbc.query(PROMPT_SELECT + "WHERE " + where,
                PlatformFeeCollectionService::prompt, key).stream().findFirst());
    }

    private static Prompt prompt(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Prompt(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getString(5), rs.getBigDecimal(6), rs.getString(7),
                rs.getObject(8, UUID.class), rs.getString(9), rs.getString(10), (Integer) rs.getObject(11),
                rs.getString(12), rs.getString(13), rs.getString(14), rs.getTimestamp(15).toLocalDateTime());
    }

    private Optional<PaymentAccount> currentAccount() {
        return companyWork.callUnder(null, "platform-fee:receiving-account", () -> {
            UUID id = settingId();
            return id == null ? Optional.<PaymentAccount>empty() : account(id).filter(PaymentAccount::getIsActive);
        });
    }

    private UUID settingId() {
        String value = jdbc.query("SELECT value FROM platform_settings WHERE key = ?",
                rs -> rs.next() ? rs.getString(1) : null, SETTING_RECEIVING_ACCOUNT);
        try {
            return value == null || value.isBlank() ? null : UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            log.error("PLATFORM_FEE receiving account setting is not an id: {}", value);
            return null;
        }
    }

    /**
     * Read with plain JDBC in platform scope: the account may belong to any company, and nothing
     * here is ever saved back.
     */
    private Optional<PaymentAccount> account(UUID id) {
        return companyWork.callUnder(null, "platform-fee:receiving-account", () -> jdbc.query(
                "SELECT id, account_type, short_code, account_reference, encrypted_consumer_key, "
                        + "encrypted_consumer_secret, encrypted_passkey, is_active FROM payment_accounts WHERE id = ?",
                (rs, n) -> PaymentAccount.builder().id(rs.getObject(1, UUID.class))
                        .accountType(PaymentAccountType.valueOf(rs.getString(2))).shortCode(rs.getString(3))
                        .accountReference(rs.getString(4)).encryptedConsumerKey(rs.getString(5))
                        .encryptedConsumerSecret(rs.getString(6)).encryptedPasskey(rs.getString(7))
                        .isActive(rs.getBoolean(8)).build(), id).stream().findFirst());
    }

    /** The fee callback lives on the same host as the sales callback unless set otherwise. */
    String callbackUrl() {
        if (callbackUrlSetting != null && !callbackUrlSetting.isBlank()) {
            return callbackUrlSetting.trim();
        }
        String sales = mpesaConfig.getCallbackUrl();
        if (sales == null || sales.isBlank()) {
            throw new IllegalStateException("Missing M-Pesa callback address");
        }
        for (String known : List.of("/api/v1/payments/mpesa/callback", "/api/payments/mpesa/callback",
                "/api/v1/hotspot/payment/callback")) {
            if (sales.trim().endsWith(known)) {
                return sales.trim().substring(0, sales.trim().length() - known.length()) + CALLBACK_PATH;
            }
        }
        java.net.URI uri = java.net.URI.create(sales.trim());
        return uri.getScheme() + "://" + uri.getAuthority() + CALLBACK_PATH;
    }

    static String message(Prompt prompt) {
        return switch (prompt.status()) {
            case PAID -> "Payment received" + (prompt.receipt() != null ? ": " + prompt.receipt() : "") + ".";
            case PENDING -> prompt.checkoutRequestId() == null ? "Sending the prompt…"
                    : "Prompt sent to " + prompt.phone() + ". Enter your M-Pesa PIN on the phone.";
            case UNCONFIRMED -> prompt.checkoutRequestId() == null ? noAnswerMessage()
                    : "M-Pesa has not confirmed this payment yet. It is still being checked; if you paid, it will be "
                    + "recorded when M-Pesa confirms it.";
            default -> failure(prompt.resultCode(), prompt.resultDescription());
        };
    }

    private static String failure(Integer code, String description) {
        if (code == null) {
            return description != null ? description : "The payment did not go through. Nothing was charged.";
        }
        return switch (code) {
            case 1032 -> "The prompt was cancelled on the phone. Nothing was charged.";
            case 1037 -> "M-Pesa could not reach that phone. Check it is on and has network, then try again.";
            case 1 -> "The M-Pesa balance is not enough for this payment. Nothing was charged.";
            case 2001 -> "The M-Pesa PIN was wrong. Nothing was charged; try again.";
            case 1019 -> "The prompt ran out of time before the PIN was entered. Nothing was charged.";
            case 1001 -> "Another M-Pesa prompt was already open on that phone. Wait a minute and try again.";
            case 1025, 9999 -> "M-Pesa could not send the prompt. Nothing was charged; try again.";
            default -> "The payment did not go through" + (description != null ? ": " + description : "")
                    + ". Nothing was charged.";
        };
    }
}
