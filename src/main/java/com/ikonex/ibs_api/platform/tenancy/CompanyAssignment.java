package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Decides which company a newly created record belongs to (blueprint P-01, P-02).
 * <ul>
 *   <li>SYSADMIN: the company named in the request, else the company selected in the
 *       dashboard; it must exist. No company = error, never a company-less record.</li>
 *   <li>Everyone else: always their own company; naming another company is refused.</li>
 * </ul>
 * Returns the canonical company code (the value today's company_id columns store).
 */
@Component
@RequiredArgsConstructor
public class CompanyAssignment {

    private final TenantRegistry tenantRegistry;

    public String resolveForNewRecord(String requestedCompany) {
        UserPrincipal caller = SecurityUtils.getCurrentUser();
        if (caller == null) {
            throw new ApiException("Not authenticated.", HttpStatus.UNAUTHORIZED);
        }
        if (SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(caller.getRole())) {
            String code = hasText(requestedCompany)
                    ? requestedCompany
                    : com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
            if (!hasText(code)) {
                throw new ApiException("Choose the company this record belongs to.", HttpStatus.BAD_REQUEST);
            }
            return canonicalCode(code);
        }
        String own = hasText(caller.getCompanyScope()) ? caller.getCompanyScope() : caller.getCompanyId();
        if (!hasText(own)) {
            throw new ApiException("Your account is not linked to a company. Ask a system administrator.",
                    HttpStatus.FORBIDDEN);
        }
        String ownCode = canonicalCode(own);
        if (hasText(requestedCompany) && !ownCode.equals(canonicalCode(requestedCompany))) {
            throw new ApiException("You cannot create records for another company.", HttpStatus.FORBIDDEN);
        }
        return ownCode;
    }

    /** Canonical code of an existing company, or a 400 naming the unknown value. */
    public String canonicalCode(String company) {
        UUID id = tenantRegistry.getId(company);
        if (id == null) {
            throw new ApiException("Unknown company: " + company, HttpStatus.BAD_REQUEST);
        }
        return tenantRegistry.getCode(id);
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}
