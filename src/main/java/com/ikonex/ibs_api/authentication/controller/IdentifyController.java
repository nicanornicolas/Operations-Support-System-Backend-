package com.ikonex.ibs_api.authentication.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.domain.company.service.TenantBranding;
import com.ikonex.ibs_api.domain.company.service.TenantBrandingService;
import com.ikonex.ibs_api.platform.identity.LoginIdentity;
import com.ikonex.ibs_api.platform.identity.PlatformBrand;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sign-in step 1. The person types their email, phone number or username (admin@company.com);
 * the answer says whether to ask for the password and which brand to show while asking.
 * <ul>
 *   <li>Not found (or deactivated, or the company is inactive): found = false, Ikonex brand.
 *       The page stays as it is.</li>
 *   <li>Company user: found = true, that company's brand.</li>
 *   <li>System administrator or investor: found = true, Ikonex brand (platform = true).</li>
 * </ul>
 * No token is issued here; step 2 is POST /api/v1/auth/userlogin with the same identifier and
 * the password. Limited to 30 look-ups per minute per IP address.
 */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
@Tag(name = "Authentication")
public class IdentifyController {

    private static final int MAX_PER_MINUTE = 30;

    private final LoginIdentity loginIdentity;
    private final TenantRegistry tenantRegistry;
    private final TenantBrandingService brandingService;
    private final PlatformBrand platformBrand;

    private final Map<String, long[]> attempts = new ConcurrentHashMap<>();

    public record IdentifyRequest(String identifier) {
    }

    /**
     * @param found    ask for the password
     * @param platform true when the brand is the Ikonex brand
     * @param brand    name, logo, colours and support contacts to show
     */
    public record IdentifyResponse(boolean found, boolean platform, TenantBranding brand) {
    }

    @Operation(summary = "Sign-in step 1: email, phone or username -> brand for the password page", security = {})
    @PublicEndpoint("POST /api/v1/auth/identify: sign-in step 1, before any login")
    @PostMapping("/identify")
    public ResponseEntity<ApiResponse<IdentifyResponse>> identify(@RequestBody(required = false) IdentifyRequest request,
                                                                  HttpServletRequest http) {
        if (tooMany(clientIp(http))) {
            return ResponseFactory.error(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Wait a minute and try again.");
        }
        Optional<LoginIdentity.Account> account = loginIdentity.find(request == null ? null : request.identifier())
                .filter(LoginIdentity.Account::canSignIn);
        IdentifyResponse response = account.map(this::branded)
                .orElseGet(() -> new IdentifyResponse(false, true, platformBrand.get()));
        return ResponseFactory.success(response.found() ? "Account found" : "Account not found", response);
    }

    private IdentifyResponse branded(LoginIdentity.Account account) {
        if (account.kind() == LoginIdentity.Kind.SYSADMIN || account.tenantId() == null) {
            return new IdentifyResponse(true, true, platformBrand.get());
        }
        String code = tenantRegistry.getCode(account.tenantId());
        return Optional.ofNullable(code)
                .flatMap(brandingService::resolveByCode)          // active companies only
                .map(brand -> new IdentifyResponse(true, false, brand))
                .orElseGet(() -> new IdentifyResponse(false, true, platformBrand.get()));
    }

    /** Fixed one-minute window per IP address. */
    private boolean tooMany(String ip) {
        long minute = System.currentTimeMillis() / 60_000;
        long[] slot = attempts.compute(ip, (key, old) -> old == null || old[0] != minute
                ? new long[]{minute, 1} : new long[]{minute, old[1] + 1});
        if (attempts.size() > 10_000) {
            attempts.entrySet().removeIf(entry -> entry.getValue()[0] != minute);
        }
        return slot[1] > MAX_PER_MINUTE;
    }

    /** The address our nginx saw (it appends it last to X-Forwarded-For). */
    private static String clientIp(HttpServletRequest http) {
        String forwarded = http.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String[] parts = forwarded.split(",");
            return parts[parts.length - 1].trim();
        }
        return http.getRemoteAddr();
    }
}