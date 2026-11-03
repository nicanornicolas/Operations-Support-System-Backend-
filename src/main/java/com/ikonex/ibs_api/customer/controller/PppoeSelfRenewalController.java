package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.customer.dto.PppoePaymentStatusResponse;
import com.ikonex.ibs_api.customer.dto.PppoeStkPushResponse;
import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.customer.service.PppoeAccountNumbers;
import com.ikonex.ibs_api.customer.service.PppoeSelfRenewalService;
import com.ikonex.ibs_api.networkdevice.service.PublicVoucherRateLimiter;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "Renew my internet": a PPPoE customer renews without staff, from any phone or computer (mobile
 * data works while their own line is cut). They enter their account number (e.g. BDK0069), see
 * their package, price and expiry, and get an M-Pesa prompt for one period on the number they
 * give; a successful payment reconnects them like any other.
 * <p>
 * No sign-in. Account numbers are short and guessable, so the page shows only a masked name and
 * phone, requests are limited per source, and prompts per account. Each request runs bound to the
 * company that owns the account.
 */
@RestController
@RequestMapping("/api/v1/public/pppoe-renew")
@Tag(name = "PPPoE self-renewal", description = "Renew a PPPoE account by its account number, without signing in")
public class PppoeSelfRenewalController {

    private static final String ACTOR = "pppoe-self-renewal";

    private final PppoeSelfRenewalService renewalService;
    private final PaymentService paymentService;
    private final TenantRunner tenantRunner;
    private final JdbcTemplate jdbcTemplate;
    private final PublicVoucherRateLimiter lookupLimiter;
    private final int promptsPerAccount;
    private final long promptWindowMillis;
    private final Map<String, Deque<Long>> promptsByAccount = new ConcurrentHashMap<>();

    public PppoeSelfRenewalController(PppoeSelfRenewalService renewalService, PaymentService paymentService,
                                      TenantRunner tenantRunner, JdbcTemplate jdbcTemplate,
                                      // the website calls through its own server, so one "source" can be many
                                      // customers: the per-account prompt limit is the real protection
                                      @Value("${pppoe.self-renewal.rate-limit.max-requests:60}") int maxRequests,
                                      @Value("${pppoe.self-renewal.rate-limit.global-max-requests:300}") int globalMaxRequests,
                                      @Value("${pppoe.self-renewal.prompts-per-account:3}") int promptsPerAccount,
                                      @Value("${pppoe.self-renewal.prompt-window-minutes:10}") long promptWindowMinutes) {
        this.renewalService = renewalService;
        this.paymentService = paymentService;
        this.tenantRunner = tenantRunner;
        this.jdbcTemplate = jdbcTemplate;
        this.lookupLimiter = new PublicVoucherRateLimiter(maxRequests, 60, globalMaxRequests);
        this.promptsPerAccount = promptsPerAccount;
        this.promptWindowMillis = promptWindowMinutes * 60_000L;
    }

    public record PayRequest(String phoneNumber) {
    }

    @GetMapping("/{accountNumber}")
    @PublicEndpoint("PPPoE self-renewal: account summary by account number (rate limited)")
    @Operation(summary = "Package, price and expiry of an account, with the customer's name and phone masked")
    public ResponseEntity<ApiResponse<PppoeSelfRenewalService.RenewalInfo>> info(@PathVariable String accountNumber,
                                                                                HttpServletRequest request) {
        lookupLimiter.check(request);
        String number = PppoeAccountNumbers.normalize(accountNumber);
        UUID tenant = requireOwner(number);
        return ResponseFactory.success("Account found", tenantRunner.callForTenant(tenant, ACTOR, () -> renewalService.info(number)));
    }

    @PostMapping("/{accountNumber}/pay")
    @PublicEndpoint("PPPoE self-renewal: M-Pesa prompt for one period (rate limited per source and per account)")
    @Operation(summary = "Send an M-Pesa prompt for one period of the account's package to the given phone")
    public ResponseEntity<ApiResponse<PppoeStkPushResponse>> pay(@PathVariable String accountNumber,
                                                                 @RequestBody PayRequest body, HttpServletRequest request) {
        lookupLimiter.check(request);
        String number = PppoeAccountNumbers.normalize(accountNumber);
        UUID tenant = requireOwner(number);
        takePrompt(number);
        PppoeStkPushResponse response = tenantRunner.callForTenant(tenant, ACTOR,
                () -> paymentService.initiateStkPushForAccountNumber(number, body == null ? null : body.phoneNumber()));
        return ResponseFactory.success("Check your phone and enter your M-Pesa PIN.", response);
    }

    @GetMapping("/{accountNumber}/payments/{paymentId}")
    @PublicEndpoint("PPPoE self-renewal: status of a payment started from the page (rate limited)")
    @Operation(summary = "Status of a payment started from the renewal page")
    public ResponseEntity<ApiResponse<PppoePaymentStatusResponse>> payment(@PathVariable String accountNumber,
                                                                           @PathVariable UUID paymentId,
                                                                           HttpServletRequest request) {
        lookupLimiter.check(request);
        String number = PppoeAccountNumbers.normalize(accountNumber);
        UUID tenant = requireOwner(number);
        return ResponseFactory.success("Payment status",
                tenantRunner.callForTenant(tenant, ACTOR, () -> paymentService.getPaymentStatusForAccountNumber(number, paymentId)));
    }

    /**
     * Company of the account with this number. Plain JDBC on its own connection, under platform
     * scope, so the request's own connection is first taken bound to that company.
     */
    private UUID requireOwner(String number) {
        if (number == null || !number.matches("[A-Z0-9]{3,20}")) {
            throw new ApiException("No account with that number.", HttpStatus.NOT_FOUND);
        }
        List<UUID> found = tenantRunner.callAsPlatform(ACTOR + ":owner", () -> jdbcTemplate.query(
                "SELECT tenant_id FROM pppoe_accounts WHERE upper(account_number) = ?",
                (rs, row) -> rs.getObject(1, UUID.class), number));
        if (found.size() != 1 || found.get(0) == null) {
            throw new ApiException("No account with that number.", HttpStatus.NOT_FOUND);
        }
        return found.get(0);
    }

    /** At most {@code prompts-per-account} prompts per account in the window: no prompt flooding. */
    private void takePrompt(String number) {
        long now = System.currentTimeMillis();
        Deque<Long> times = promptsByAccount.computeIfAbsent(number, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() > promptWindowMillis) {
                times.pollFirst();
            }
            if (times.size() >= promptsPerAccount) {
                throw new ApiException("Several payment prompts were sent for this account just now. "
                        + "Wait a few minutes, then try again.", HttpStatus.TOO_MANY_REQUESTS);
            }
            times.addLast(now);
        }
    }
}
