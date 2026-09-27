package com.ikonex.ibs_api.tv.security;

import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.tv.exception.TvApiException;
import com.ikonex.ibs_api.tv.exception.TvErrorCodes;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/**
 * Authenticates eligible/initiate/status callers: EITHER a valid
 * {@code X-TV-Portal-Token} OR a staff/customer JWT. When the portal header is
 * present it wins (and must be valid); a bad token never falls back to the JWT.
 * <p>
 * JWT tenancy: SYSADMIN acts in the company selected by {@code X-Company-Context}
 * (or an explicit {@code companyCode}); every other role acts only in its own
 * {@code companyId}, and naming another company is 403 {@code TV_TENANT_FORBIDDEN}.
 */
@Component
@RequiredArgsConstructor
public class TvCallerResolver {

    static final Set<String> ALLOWED_JWT_ROLES = Set.of("SYSADMIN", "ADMIN", "01", "02", "03", "CUSTOMER", "05");

    private final TvPortalTokenService tokenService;

    /**
     * @param portalToken      value of {@code X-TV-Portal-Token} (nullable)
     * @param requestedCompany company the request names (query/body), nullable
     * @param requireCompany   false only for reads a SYSADMIN may do across tenants
     */
    public TvCaller resolve(String portalToken, String requestedCompany, boolean requireCompany) {
        String requested = blankToNull(requestedCompany);
        if (portalToken != null && !portalToken.isBlank()) {
            TvPortalTokenService.Claims claims = tokenService.verify(portalToken);
            if (requested != null && !requested.equalsIgnoreCase(claims.c())) {
                throw mismatch("company");
            }
            return new TvCaller(TvCaller.Kind.PORTAL, claims.c(), claims.s(), claims.r(), claims.m(), claims.p(), null, null);
        }

        UserPrincipal principal = SecurityUtils.getCurrentUser();
        if (principal == null) {
            throw new TvApiException(HttpStatus.UNAUTHORIZED, TvErrorCodes.AUTHENTICATION_REQUIRED,
                    "Send X-TV-Portal-Token (from /api/v1/tv/devices/verify) or a bearer JWT");
        }
        String role = principal.getRole() == null ? "" : principal.getRole().toUpperCase();
        if (!ALLOWED_JWT_ROLES.contains(role)) {
            throw new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.TENANT_FORBIDDEN, "Role not allowed on TV endpoints");
        }
        String company;
        if (SecurityUtils.ROLE_SYSADMIN.equals(role)) {
            String selected = blankToNull(TenantContext.getCompanyCode());
            if (selected != null && requested != null && !selected.equalsIgnoreCase(requested)) {
                throw new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.TENANT_FORBIDDEN,
                        "companyCode differs from the selected company context");
            }
            company = selected != null ? selected : requested;
            if (company == null && requireCompany) {
                throw new TvApiException(HttpStatus.BAD_REQUEST, TvErrorCodes.TENANT_UNRESOLVED,
                        "SYSADMIN must select a company (X-Company-Context header or companyCode)");
            }
        } else {
            company = blankToNull(principal.getCompanyId());
            if (company == null) {
                throw new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.TENANT_FORBIDDEN, "Account has no company");
            }
            if (requested != null && !requested.equalsIgnoreCase(company)) {
                throw new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.TENANT_FORBIDDEN,
                        "Not allowed to act in another company");
            }
        }
        return new TvCaller(TvCaller.Kind.JWT, company, blankToNull(principal.getStationId()), null,
                null, null, principal.getUsername(), role);
    }

    private static TvApiException mismatch(String what) {
        return new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.PORTAL_TOKEN_MISMATCH,
                "TV portal token was issued for a different " + what, Map.of("field", what));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
