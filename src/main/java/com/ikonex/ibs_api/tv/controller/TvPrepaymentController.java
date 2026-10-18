package com.ikonex.ibs_api.tv.controller;

import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.common.web.RequestIdFilter;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.tv.dto.TvDeviceVerifyRequest;
import com.ikonex.ibs_api.tv.dto.TvDeviceVerifyResponse;
import com.ikonex.ibs_api.tv.dto.TvPackageOption;
import com.ikonex.ibs_api.tv.dto.TvPaymentInitiateRequest;
import com.ikonex.ibs_api.tv.dto.TvPaymentInitiateResponse;
import com.ikonex.ibs_api.tv.dto.TvPaymentStatusResponse;
import com.ikonex.ibs_api.tv.exception.TvApiException;
import com.ikonex.ibs_api.tv.security.TvCaller;
import com.ikonex.ibs_api.tv.security.TvCallerResolver;
import com.ikonex.ibs_api.tv.security.TvClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import com.ikonex.ibs_api.tv.security.TvPortalTokenService;
import com.ikonex.ibs_api.tv.service.TvPrepaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TV captive-portal purchase API.
 *
 * <pre>
 * Endpoint                                   Public  Portal token  Customer JWT  Staff JWT
 * POST /api/v1/tv/devices/verify              yes    -             yes           yes
 * GET  /api/v1/tv/packages/eligible           no     yes           yes           yes
 * POST /api/v1/tv/payments/initiate           no     yes           yes           yes
 * GET  /api/v1/tv/payments/{ref}/status       no     yes           yes (own)     yes (tenant)
 * </pre>
 * URL-level security permits all four; authentication is enforced here
 * (TvCallerResolver) so a captive-portal user without a JWT can use the signed
 * portal token. Errors use the standard envelope with {@code message} = stable code
 * and {@code data} = {code, detail, requestId, ...}.
 */
@PublicEndpoint("TV portal — device check, packages and payment before sign-in")
@RestController
@RequestMapping("/api/v1/tv")
@RequiredArgsConstructor
@Tag(name = "TV Prepayment", description = """
        TV device verification, packages and pre-payment for captive-portal users. Money is decimal \
        string scale 2 in KES; timestamps are UTC ISO-8601 instants. Error envelope: \
        {status, success:false, message:<CODE>, data:{code, detail, requestId, ...}, timestamp}.""")
public class TvPrepaymentController {

    private static final String AUTH_DOC = """
            Auth: header X-TV-Portal-Token (from POST /api/v1/tv/devices/verify) OR a bearer JWT with role \
            SYSADMIN, ADMIN, 01, 02, 03, CUSTOMER or 05. When X-TV-Portal-Token is present it is used and must \
            be valid (401 TV_PORTAL_TOKEN_INVALID / TV_PORTAL_TOKEN_EXPIRED); a request naming another company, \
            MAC or phone than the token binds gets 403 TV_PORTAL_TOKEN_MISMATCH. JWT callers act only in their \
            own company (SYSADMIN: the X-Company-Context company); otherwise 403 TV_TENANT_FORBIDDEN. \
            No credentials: 401 TV_AUTHENTICATION_REQUIRED.""";

    private final TvPrepaymentService tvPrepaymentService;
    private final TvCallerResolver callerResolver;
    private final TvClientIpResolver clientIpResolver;
    private final com.ikonex.ibs_api.tv.service.TvVoucherService tvVoucherService;

    @PostMapping("/devices/verify")
    @Operation(summary = "Verify a TV device and get a portal token (public)", description = """
            Public (no JWT needed). Anonymous callers: the tenant comes ONLY from the router serving the \
            server-derived client IP (remote address; X-Forwarded-For only through server.trusted-proxy-count \
            trusted proxies); body routerIdentity/companyId are cross-checks (400 TV_TENANT_MISMATCH) and never \
            select a tenant; no router match is 503 TV_TENANT_UNRESOLVED. JWT callers may name the router and \
            fall back to their own company. Returns a 30-minute HMAC-SHA256 portalToken binding companyCode, \
            stationId, normalizedMac and normalizedPhone. existingCustomer is returned only to JWT callers; \
            for anonymous callers the answer is identical whether the phone is unknown, a customer here, or a \
            customer of another company (no enumeration). Rate limit: tv.rate-limit.verify-per-ip-per-minute \
            (429 TV_RATE_LIMITED, data.retryAfterSeconds). Errors: 422 TV_INVALID_PHONE / TV_INVALID_MAC, \
            503 TV_PORTAL_TOKEN_NOT_CONFIGURED.""")
    @ApiResponse(responseCode = "200", description = "Verification result with portal token",
            content = @Content(schema = @Schema(implementation = TvDeviceVerifyResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TvDeviceVerifyResponse>> verifyDevice(
            @Valid @RequestBody TvDeviceVerifyRequest request, HttpServletRequest httpRequest) {
        boolean jwtCaller = SecurityUtils.getCurrentUser() != null;
        return ResponseFactory.success("TV device verification completed",
                tvPrepaymentService.verify(request, jwtCaller, clientIpResolver.clientIp(httpRequest)));
    }

    @GetMapping("/devices/nearby")
    @Operation(summary = "List devices on the caller's hotspot router for the TV picker (public)", description = """
            Public. The router is the signed portal router (rid/sig) or, without one, the router whose hotspot \
            subnet holds ip; 403 when neither identifies a router. Returns bound DHCP leases other than the \
            caller's, each with a masked MAC and a 15-minute deviceToken for POST /devices/verify. Shares the \
            verify rate limit (429 TV_RATE_LIMITED). 503 when the router cannot be reached.""")
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<List<com.ikonex.ibs_api.tv.dto.TvNearbyDevice>>> nearbyDevices(
            @Parameter(description = "The caller's hotspot address from the router redirect; optional with a signed portal router.")
            @RequestParam(required = false) String ip, HttpServletRequest httpRequest) {
        return ResponseFactory.success("Nearby devices loaded",
                tvPrepaymentService.nearbyDevices(ip, clientIpResolver.clientIp(httpRequest)));
    }

    @GetMapping("/packages/eligible")
    @Operation(summary = "List TV packages purchasable in the caller's tenant", description = AUTH_DOC + """
             Returns only TV-category packages that are active, approved and owned by the tenant (or unscoped \
            legacy packages). stationId is accepted for compatibility; packages are not station-scoped.""")
    @ApiResponse(responseCode = "200", description = "TV-only eligible package list")
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<List<TvPackageOption>>> getEligiblePackages(
            @Parameter(in = ParameterIn.HEADER, name = TvPortalTokenService.HEADER)
            @RequestHeader(value = TvPortalTokenService.HEADER, required = false) String portalToken,
            @RequestParam(required = false) String companyCode,
            @RequestParam(required = false) String stationId,
            @RequestParam(required = false) String macAddress) {
        TvCaller caller = callerResolver.resolve(portalToken, companyCode, true);
        return ResponseFactory.success("TV packages loaded", tvPrepaymentService.eligiblePackages(caller, stationId, macAddress));
    }

    @PostMapping("/payments/initiate")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Initiate a TV package pre-payment (M-Pesa STK push)", description = AUTH_DOC + """
             Idempotency: header Idempotency-Key is required (8-120 chars [A-Za-z0-9._:-], UUID recommended; \
            400 IDEMPOTENCY_KEY_REQUIRED / IDEMPOTENCY_KEY_INVALID). Scope = caller (portal token binding or JWT \
            username) + endpoint + key, bound to a SHA-256 of the canonical body (company, packageId, amount, \
            payer phone, customer phone, MAC, customerId). Same key + same body: the first response is replayed \
            (201 with replayed=true, or the same 502) and no second STK push is ever sent. Same key + different \
            body: 422 IDEMPOTENCY_KEY_REUSED. Concurrent duplicate still running: 409 \
            IDEMPOTENCY_REQUEST_IN_PROGRESS (retry with the same key). Keys are remembered 24h in the cache and \
            permanently through the payment row. Validation errors (422, 409 AMOUNT_MISMATCH) do not spend the key. \
            Amount: submittedAmount must equal the server price, else 409 with message AMOUNT_MISMATCH and \
            data.serverAmount (decimal string), data.submittedAmount, data.currency, data.packageId; show the \
            corrected amount and resubmit. Packages priced with cents are refused (422 TV_PACKAGE_PRICE_INVALID, \
            data.reason PRICE_NOT_WHOLE_SHILLINGS): M-Pesa STK only charges whole shillings. No ledger posting \
            and no provisioning happen here; both run only after the committed M-Pesa confirmation. \
            502 TV_STK_NOT_ACCEPTED: M-Pesa provably refused the push (not sent, or Daraja 4xx / non-zero \
            ResponseCode), no money taken, the key is spent (use a new key). 502 TV_STK_OUTCOME_UNKNOWN \
            (timeout, 5xx, transport error): the prompt MAY have reached the phone; do not start another payment \
            and do not say no money was taken; poll data.statusUrl (pendingReason STK_OUTCOME_UNKNOWN). \
            Owner rules: portal token = the bound phone; CUSTOMER/05 JWT = the caller's own account (customerId \
            ignored, a different customerPhone is 403 TV_OWNER_MISMATCH); staff may pass a customerId of their \
            tenant. Abuse limits, charged only when a new STK push is sent (replays are free): per IP, MAC, payer \
            phone and caller (429 TV_RATE_LIMITED), and at most tv.payment.max-pending-per-mac (1) / \
            -per-payer (2) open payments (409 TV_PAYMENT_ALREADY_PENDING with data.transactionReference). \
            A phone registered only with another company is 409 TV_CUSTOMER_PHONE_OTHER_TENANT here (not at verify).""")
    @ApiResponse(responseCode = "201", description = "STK push accepted",
            content = @Content(schema = @Schema(implementation = TvPaymentInitiateResponse.class)))
    @ApiResponse(responseCode = "409", description = "AMOUNT_MISMATCH or IDEMPOTENCY_REQUEST_IN_PROGRESS",
            content = @Content(examples = @ExampleObject(name = "AMOUNT_MISMATCH", value = """
                    {"status":409,"success":false,"message":"AMOUNT_MISMATCH",
                     "data":{"code":"AMOUNT_MISMATCH","detail":"The package price changed; confirm serverAmount and resubmit",
                             "serverAmount":"1500.00","submittedAmount":"1400.00","currency":"KES","packageId":"42",
                             "requestId":"3f0c..."},
                     "timestamp":"2026-09-26T07:15:04Z"}""")))
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED, TV_PACKAGE_*, TV_INVALID_PHONE, TV_INVALID_MAC")
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TvPaymentInitiateResponse>> initiatePayment(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Parameter(in = ParameterIn.HEADER, name = TvPortalTokenService.HEADER)
            @RequestHeader(value = TvPortalTokenService.HEADER, required = false) String portalToken,
            @Valid @RequestBody TvPaymentInitiateRequest request, HttpServletRequest httpRequest) {
        TvCaller caller = callerResolver.resolve(portalToken, null, true);
        TvPaymentInitiateResponse response = tvPrepaymentService.initiate(request, idempotencyKey, caller,
                clientIpResolver.clientIp(httpRequest));
        return ResponseFactory.created(Boolean.TRUE.equals(response.getReplayed())
                ? "TV payment already initiated (idempotent replay)" : "TV payment initiated", response);
    }

    @PostMapping("/vouchers/redeem")
    @Operation(summary = "Redeem a TV voucher for a TV (TV portal or staff)", description = """
            Public with X-TV-Portal-Token (the TV, phone and router come from the token), or a staff JWT \
            (SYSADMIN with a selected company, ADMIN, 01, 02, 03) sending macAddress and customerPhone. \
            The voucher must be a TV voucher of the caller's company; a voucher sold for one router is \
            refused on another (403 TV_VOUCHER_WRONG_SITE). Grants the same TV access as a purchase; a TV \
            with time left gets the voucher's time added. Redeeming again for the same TV changes nothing \
            (alreadyRedeemed=true); for another TV it is 409 TV_VOUCHER_USED. Other errors: 404 \
            TV_VOUCHER_NOT_FOUND, 409 TV_VOUCHER_NOT_TV, 410 TV_VOUCHER_VOID, 429 TV_RATE_LIMITED.""")
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<com.ikonex.ibs_api.tv.dto.TvVoucherRedeemResponse>> redeemVoucher(
            @Parameter(in = ParameterIn.HEADER, name = TvPortalTokenService.HEADER)
            @RequestHeader(value = TvPortalTokenService.HEADER, required = false) String portalToken,
            @Valid @RequestBody com.ikonex.ibs_api.tv.dto.TvVoucherRedeemRequest request,
            HttpServletRequest httpRequest) {
        TvCaller caller = callerResolver.resolve(portalToken, null, true);
        com.ikonex.ibs_api.tv.dto.TvVoucherRedeemResponse response =
                tvVoucherService.redeem(request, caller, clientIpResolver.clientIp(httpRequest));
        return ResponseFactory.success(response.isAlreadyRedeemed()
                ? "This voucher was already redeemed for this TV" : "TV voucher redeemed", response);
    }

    @GetMapping("/payments/{transactionRef}/status")
    @Operation(summary = "Get TV payment and provisioning status (read-only)", description = AUTH_DOC + """
             Ownership: a portal token reads only payments for its company, MAC and phone; a customer JWT only \
            payments for its own phone; staff only their company (SYSADMIN any, or the selected company). \
            Anything else is 404 TV_TRANSACTION_NOT_FOUND (existence is not revealed). Polling has no side \
            effects. state is the money state (SETTLED is terminal); provisioningState tracks the entitlement; \
            supportReference is what to quote to support when provisioningState is RETRYING or PARKED.""")
    @ApiResponse(responseCode = "200", description = "TV payment and entitlement status",
            content = @Content(schema = @Schema(implementation = TvPaymentStatusResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TvPaymentStatusResponse>> getPaymentStatus(
            @Parameter(in = ParameterIn.HEADER, name = TvPortalTokenService.HEADER)
            @RequestHeader(value = TvPortalTokenService.HEADER, required = false) String portalToken,
            @PathVariable String transactionRef) {
        TvCaller caller = callerResolver.resolve(portalToken, null, false);
        return ResponseFactory.success("TV payment status loaded", tvPrepaymentService.status(transactionRef, caller));
    }

    /** Stable-code envelope for TV errors: message = code, data = {code, detail, requestId, ...}. */
    @ExceptionHandler(TvApiException.class)
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<Map<String, String>>> handleTvError(TvApiException ex) {
        Map<String, String> data = new LinkedHashMap<>(ex.getData());
        String requestId = RequestIdFilter.currentRequestId();
        if (requestId != null) {
            data.put("requestId", requestId);
        }
        return ResponseFactory.error(ex.getStatus(), ex.getCode(), data);
    }
}
