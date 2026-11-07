package com.ikonex.ibs_api.paymentintegration.controller;

import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.customer.service.PppoeAccountNumbers;
import com.ikonex.ibs_api.paymentintegration.service.PaybillTransactionRegister;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * M-Pesa C2B: a customer pays the company's paybill directly, typing their PPPoE account number
 * (e.g. BDK0069) as the "Account Number". Safaricom calls these URLs once they are registered for
 * the paybill (C2B Register URL); until then the hourly Daraja pull does the same matching, later.
 * <p>
 * The confirmation renews the account as a paid prompt would. It is answered "accepted" whatever
 * happens here: the money is already taken. Every payment is first stored in the paybill
 * register ({@link PaybillTransactionRegister}); one that cannot be matched (unknown number, no
 * package, less than the price) stays there for staff, on the M-Pesa reconciliation screen.
 * Gated like the STK callbacks in SecurityConfig (Safaricom addresses or the callback token).
 * The path holds no "mpesa": Safaricom refuses C2B URLs containing M-Pesa, Safaricom, exe, cmd,
 * sql or query in any case.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/payments/paybill")
@RequiredArgsConstructor
@Tag(name = "M-Pesa C2B", description = "Paybill payments made with an account number")
public class MpesaC2bController {

    private static final String ACTOR = "mpesa-c2b";
    private static final Map<String, Object> ACCEPTED = Map.of("ResultCode", 0, "ResultDesc", "Accepted");

    private final PaymentService paymentService;
    private final TenantRunner tenantRunner;
    private final PaybillTransactionRegister register;
    private final com.ikonex.ibs_api.paymentintegration.service.PaybillPromptMatcher matcher;
    private final ObjectMapper objectMapper;

    @PostMapping("/validation")
    @PublicEndpoint("M-Pesa C2B validation (IP/token gated in SecurityConfig)")
    @Operation(summary = "M-Pesa C2B validation: every payment is accepted")
    public ResponseEntity<Map<String, Object>> validation(@RequestBody(required = false) Map<String, Object> body) {
        return ResponseEntity.ok(ACCEPTED);
    }

    @PostMapping("/confirmation")
    @PublicEndpoint("M-Pesa C2B confirmation (IP/token gated in SecurityConfig)")
    @Operation(summary = "M-Pesa C2B confirmation: renews the PPPoE account named as the Account Number")
    public ResponseEntity<Map<String, Object>> confirmation(@RequestBody Map<String, Object> body) {
        String receipt = text(body, "TransID");
        String billRef = text(body, "BillRefNumber");
        String accountNumber = PppoeAccountNumbers.normalize(billRef);
        String shortCode = text(body, "BusinessShortCode");
        BigDecimal amount = amount(text(body, "TransAmount"));
        String phone = text(body, "MSISDN");
        if (receipt == null || receipt.isBlank()) {
            log.warn("[C2B] confirmation without a receipt: {}", body == null ? null : body.keySet());
            return ResponseEntity.ok(ACCEPTED);
        }
        // Stored first, whatever happens next: a payment staff cannot match is still found
        // on the reconciliation screen and in the search.
        tenantRunner.callAsPlatform(ACTOR + ":record", () -> {
            register.record(new PaybillTransactionRegister.Line(receipt, shortCode, amount, billRef, accountNumber,
                    phone, text(body, "FirstName"), PaybillTransactionRegister.parseTime(text(body, "TransTime")),
                    PaybillTransactionRegister.SOURCE_C2B, json(body)));
            return null;
        });
        if (PaybillTransactionRegister.isPromptReference(billRef)) {
            // a prompt IBS sent: its own callback settles it. Recognised now if that callback came
            // first; otherwise it waits, and the register's matcher decides within minutes.
            matcher.matchNow(receipt);
            return ResponseEntity.ok(ACCEPTED);
        }
        if (accountNumber == null || accountNumber.isBlank() || amount == null) {
            log.warn("[C2B] {} paid {} to {} without an account number: left for review", receipt, amount, shortCode);
            review(receipt, PaybillTransactionRegister.REASON_NO_ACCOUNT_NUMBER, null, shortCode);
            return ResponseEntity.ok(ACCEPTED);
        }
        UUID tenant = ownerOf(accountNumber, shortCode);
        if (tenant == null) {
            log.warn("[C2B] {} paid {} to {} with account number {}: no PPPoE account of that paybill's company has it; "
                    + "left for review", receipt, amount, shortCode, accountNumber);
            review(receipt, PaybillTransactionRegister.REASON_UNKNOWN_ACCOUNT, null, shortCode);
            return ResponseEntity.ok(ACCEPTED);
        }
        PaymentService.AccountNumberOutcome outcome = null;
        try {
            outcome = tenantRunner.callForTenant(tenant, ACTOR, () ->
                    paymentService.settleByAccountNumber(accountNumber, receipt, amount, phone, "M-Pesa Paybill"));
            log.info("[C2B] {} paid {} to {} for {}: {}", receipt, amount, shortCode, accountNumber, outcome);
        } catch (RuntimeException ex) {
            log.error("[C2B] {} for {} not settled: {}; the hourly pull will try again", receipt, accountNumber, ex.getMessage(), ex);
        }
        String result = PaybillTransactionRegister.outcomeOf(outcome);
        String reason = PaybillTransactionRegister.reasonOf(outcome);
        tenantRunner.callAsPlatform(ACTOR + ":outcome", () -> register.outcome(receipt, result, reason, tenant));
        return ResponseEntity.ok(ACCEPTED);
    }

    /**
     * A line no account claims: it belongs to the company that owns the paybill alone, and on a
     * shared paybill to nobody, so only system administrators see it.
     */
    private void review(String receipt, String reason, UUID tenant, String shortCode) {
        tenantRunner.callAsPlatform(ACTOR + ":outcome", () -> register.outcome(receipt,
                PaybillTransactionRegister.NEEDS_REVIEW, reason, tenant != null ? tenant : register.soleOwner(shortCode)));
    }

    /**
     * Company of the account with this number, if that company receives payments on this paybill
     * (its own or a shared one). On its own connection, under platform scope, so the
     * settlement's connection is first taken bound to the company (see PaymentCallbackGateway).
     */
    private UUID ownerOf(String accountNumber, String shortCode) {
        return tenantRunner.callAsPlatform(ACTOR + ":owner", () -> register.accountOwner(accountNumber, shortCode));
    }

    private String json(Map<String, Object> body) {
        try {
            return objectMapper.writeValueAsString(body);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String text(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        return value == null ? null : String.valueOf(value).trim();
    }

    private static BigDecimal amount(String value) {
        try {
            return value == null ? null : new BigDecimal(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
