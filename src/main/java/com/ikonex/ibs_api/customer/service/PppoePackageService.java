package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.PppoePackageRequest;
import com.ikonex.ibs_api.customer.dto.PppoePackageResponse;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PppoePackageService {

    private final PppoePackageRepository pppoePackageRepository;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAccess companyAccess;
    private final com.ikonex.ibs_api.platform.tenancy.TenantRegistry tenantRegistry;
    private final com.ikonex.ibs_api.security.service.ScopedQueryService scopedQueryService;

    @Transactional
    public PppoePackageResponse createPackage(PppoePackageRequest request) {
        if (request.getName() == null || request.getName().trim().isEmpty()) {
            throw new ApiException("Package name is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getUploadSpeed() == null) {
            throw new ApiException("Upload speed is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getDownloadSpeed() == null) {
            throw new ApiException("Download speed is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getDurationDays() == null || request.getDurationDays() <= 0) {
            throw new ApiException("Duration days is required and must be greater than zero", HttpStatus.BAD_REQUEST);
        }
        if (request.getMaxDevices() != null && request.getMaxDevices() < 1) {
            throw new ApiException("maxDevices must be at least 1", HttpStatus.BAD_REQUEST);
        }

        // A package belongs to one company: the caller's, or the one a SYSADMIN has selected.
        UUID tenantId = tenantRegistry.getId(companyAssignment.resolveForNewRecord(null));
        if (pppoePackageRepository.findByNameAndTenantId(request.getName(), tenantId).isPresent()) {
            throw new ApiException("Package with name already exists", HttpStatus.CONFLICT);
        }

        PppoePackage pkg = PppoePackage.builder()
                .tenantId(tenantId)
                .name(request.getName())
                .uploadSpeed(request.getUploadSpeed())
                .downloadSpeed(request.getDownloadSpeed())
                .durationDays(request.getDurationDays())
                .mikrotikRateLimit(request.getMikrotikRateLimit())
                .maxDevices(request.getMaxDevices() != null ? request.getMaxDevices() : 1)
                .idleTimeoutSeconds(request.getIdleTimeoutSeconds())
                .acctInterimIntervalSeconds(request.getAcctInterimIntervalSeconds())
                .dataCapMb(request.getDataCapMb())
                .loginTimeWindow(request.getLoginTimeWindow())
                .isActive(true)
                .build();

        PppoePackage saved = pppoePackageRepository.save(pkg);

        return toResponse(saved);
    }

    public List<PppoePackageResponse> getAllPackages() {
        // own company's packages; a SYSADMIN with no company selected sees every company's
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        List<PppoePackage> packages = scope == null
                ? pppoePackageRepository.findAll()
                : tenantRegistry.getId(scope) == null
                        ? List.of()     // unknown company: nothing, never the unassigned packages
                        : pppoePackageRepository.findByTenantId(tenantRegistry.getId(scope));
        return packages.stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    public PppoePackageResponse getPackageById(UUID id) {
        PppoePackage pkg = pppoePackageRepository.findById(id)
                .orElseThrow(() -> new ApiException("Package not found", HttpStatus.NOT_FOUND));
        companyAccess.requireTenantOrNotFound(pkg.getTenantId(), "Package not found");

        return toResponse(pkg);
    }

    private PppoePackageResponse toResponse(PppoePackage pkg) {
        return PppoePackageResponse.builder()
                .id(pkg.getId())
                .name(pkg.getName())
                .uploadSpeed(pkg.getUploadSpeed())
                .downloadSpeed(pkg.getDownloadSpeed())
                .durationDays(pkg.getDurationDays())
                .price(pkg.getPrice())
                .mikrotikRateLimit(pkg.getMikrotikRateLimit())
                .maxDevices(pkg.getMaxDevices())
                .idleTimeoutSeconds(pkg.getIdleTimeoutSeconds())
                .acctInterimIntervalSeconds(pkg.getAcctInterimIntervalSeconds())
                .dataCapMb(pkg.getDataCapMb())
                .loginTimeWindow(pkg.getLoginTimeWindow())
                .build();
    }
}
