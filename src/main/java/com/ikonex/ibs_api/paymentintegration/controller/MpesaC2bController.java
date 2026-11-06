package com.ikonex.ibs_api.paymentintegration.controller;

import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.customer.service.PppoeAccountNumbers;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * M-Pesa C2B: a customer pays the company's paybill directly, typing their PPPoE account number
 * (e.g. BDK0069) as the "Account Number". Safaricom calls these URLs once they are registered for
 * the paybill (C2B Register URL); until then the hourly Daraja pull does the same matching, later.
 * <p>
 * The confirmation renews the account as a paid prompt would. It is answered "accepted" whatever
 * happens here: the money is already taken, and a payment that cannot be matched (unknown number,
 * no package, less than the price) is left for staff in the payment reconciliation.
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
    private final JdbcTemplate jdbcTemplate;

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
        String accountNumber = PppoeAccountNumbers.normalize(text(body, "BillRefNumber"));
        String shortCode = text(body, "BusinessShortCode");
        BigDecimal amount = amount(text(body, "TransAmount"));
        String phone = text(body, "MSISDN");
        if (receipt == null || accountNumber == null || accountNumber.isBlank() || amount == null) {
            log.warn("[C2B] confirmation without receipt, account number or amount: {}", body.keySet());
            return ResponseEntity.ok(ACCEPTED);
        }
        UUID tenant = ownerOf(accountNumber, shortCode);
        if (tenant == null) {
            log.warn("[C2B] {} paid {} to {} with account number {}: no PPPoE account of that paybill's company has it; "
                    + "left for the payment reconciliation", receipt, amount, shortCode, accountNumber);
            return ResponseEntity.ok(ACCEPTED);
        }
        try {
            var outcome = tenantRunner.callForTenant(tenant, ACTOR, () ->
                    paymentService.settleByAccountNumber(accountNumber, receipt, amount, phone, "M-Pesa Paybill"));
            log.info("[C2B] {} paid {} to {} for {}: {}", receipt, amount, shortCode, accountNumber, outcome);
        } catch (RuntimeException ex) {
            log.error("[C2B] {} for {} not settled: {}; the hourly pull will try again", receipt, accountNumber, ex.getMessage(), ex);
        }
        return ResponseEntity.ok(ACCEPTED);
    }

    /**
     * Company of the account with this number, if that company receives payments on this paybill
     * (its own or a shared one). Plain JDBC on its own connection, under platform scope, so the
     * settlement's connection is first taken bound to the company (see PaymentCallbackGateway).
     */
    private UUID ownerOf(String accountNumber, String shortCode) {
        if (shortCode == null || shortCode.isBlank()) {
            return null;
        }
        return tenantRunner.callAsPlatform(ACTOR + ":owner", () -> {
            List<UUID> found = jdbcTemplate.query("""
                    SELECT a.tenant_id
                      FROM pppoe_accounts a
                     WHERE upper(a.account_number) = upper(?)
                       AND EXISTS (SELECT 1 FROM payment_accounts pa
                                    WHERE pa.company_id = a.tenant_id AND pa.short_code = ? AND pa.is_active)
                    """, (rs, row) -> rs.getObject(1, UUID.class), accountNumber, shortCode.trim());
            return found.size() == 1 ? found.get(0) : null;
        });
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
