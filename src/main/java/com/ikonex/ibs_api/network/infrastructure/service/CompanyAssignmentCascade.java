package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.network.infrastructure.entity.Location;
import com.ikonex.ibs_api.network.infrastructure.entity.Station;
import com.ikonex.ibs_api.network.infrastructure.repository.StationRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Single source of truth for router → company assignment.
 *
 * Cascade:
 *  - Staff (non-platform) users are strictly locked to their authenticated
 *    {@link UserPrincipal#getCompanyScope()}; an explicit different code is a 403.
 *  - Platform (SYSADMIN/ADMIN) users: explicit request code → station→location
 *    company inheritance → the platform default.
 *
 * Mirrors {@code RouterProvisioningService.effectiveCompany}.
 */
@Component
@RequiredArgsConstructor
public class CompanyAssignmentCascade {

    private final StationRepository stationRepository;

    @Value("${mpesa.default-company-code:CMP-BDK-001}")
    private String defaultCompanyCode;

    public static boolean isPlatformAdmin(UserPrincipal principal) {
        if (principal == null) return false;
        String role = principal.getRole();
        return role != null
                && ("SYSADMIN".equalsIgnoreCase(role) || "ADMIN".equalsIgnoreCase(role));
    }

    public String resolve(String requestedCompanyCode, Long stationIdxno) {
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        if (principal == null) {
            throw new ApiException("Authentication required to onboard a router", HttpStatus.FORBIDDEN);
        }

        if (!isPlatformAdmin(principal)) {
            String scope = principal.getCompanyScope();
            if (scope == null || scope.isBlank()) {
                throw new ApiException("Company scope missing for user " + principal.getUsername(),
                        HttpStatus.FORBIDDEN);
            }
            if (requestedCompanyCode != null && !requestedCompanyCode.isBlank()
                    && !requestedCompanyCode.equalsIgnoreCase(scope)) {
                throw new ApiException("Company scope mismatch: requested " + requestedCompanyCode
                        + " but caller is scoped to " + scope, HttpStatus.FORBIDDEN);
            }
            return scope;
        }

        if (requestedCompanyCode != null && !requestedCompanyCode.isBlank()) {
            return requestedCompanyCode;
        }

        if (stationIdxno != null) {
            Station station = stationRepository.findById(stationIdxno)
                    .orElseThrow(() -> new ApiException("Selected station POP not found: " + stationIdxno,
                            HttpStatus.NOT_FOUND));
            if (station.getLocation() != null) {
                Location location = station.getLocation();
                if (location.getCompanyId() != null && !location.getCompanyId().isBlank()) {
                    return location.getCompanyId();
                }
            }
        }

        return defaultCompanyCode;
    }
}