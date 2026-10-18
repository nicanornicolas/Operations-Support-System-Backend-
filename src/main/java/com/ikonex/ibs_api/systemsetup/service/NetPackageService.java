package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.dto.NetPackagePatchRequest;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageRequest;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse;
import com.ikonex.ibs_api.systemsetup.dto.PublicPackageResponse;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.security.service.ScopedQueryService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class NetPackageService {

    private final NetPackageRepository netPackageRepository;
    private final ScopedQueryService scopedQueryService;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;

    @Transactional
    public NetPackageResponse create(NetPackageRequest request) {
        // Every package belongs to one company (D-13): a SYSADMIN viewing all companies
        // must choose one; everyone else creates for their own company.
        String companyId = companyAssignment.resolveForNewRecord(request.getCompanyId());

        if (netPackageRepository.existsByCompanyIdAndPackageNameIgnoreCase(companyId, request.getPackageName())) {
            throw new ApiException("Package name already exists", HttpStatus.CONFLICT);
        }

        if (request.getMaxDevices() != null && request.getMaxDevices() < 1) {
            throw new ApiException("maxDevices must be at least 1", HttpStatus.BAD_REQUEST);
        }

        String serviceType = requestedServiceType(request.getServiceType(), request.getPackageCategory());

        NetPackage pkg = NetPackage.builder()
                .packageName(request.getPackageName())
                .serviceType(serviceType)
                .companyId(companyId)
                .price(request.getPrice())
                .packageCategory(request.getPackageCategory())
                .validityType(request.getValidityType())
                .validityValue(request.getValidityValue())
                .bandwidthType(request.getBandwidthType())
                .activeStatus(request.getActiveStatus() != null ? request.getActiveStatus() : true)
                .speedDownload(request.getSpeedDownload())
                .speedUpload(request.getSpeedUpload())
                .enableBurst(request.getEnableBurst() != null ? request.getEnableBurst() : false)
                .rateLimit(request.getRateLimit())
                .burstLimit(request.getBurstLimit())
                .burstThreshold(request.getBurstThreshold())
                .burstTime(request.getBurstTime())
                .createdBy(request.getCreatedBy())
                .isApproved(false)
                .maxDevices(request.getMaxDevices() != null ? request.getMaxDevices() : 1)
                .idleTimeoutSeconds(request.getIdleTimeoutSeconds())
                .acctInterimIntervalSeconds(request.getAcctInterimIntervalSeconds())
                .dataCapMb(request.getDataCapMb())
                .loginTimeWindow(request.getLoginTimeWindow())
                .build();

        return toResponse(netPackageRepository.save(pkg));
    }
  
    /** HOTSPOT or TV; blank falls back to the old rule (category "TV" is a TV package). */
    static String requestedServiceType(String serviceType, String packageCategory) {
        if (serviceType == null || serviceType.isBlank()) {
            return "TV".equalsIgnoreCase(packageCategory == null ? null : packageCategory.trim()) ? "TV" : "HOTSPOT";
        }
        String normalized = serviceType.trim().toUpperCase(java.util.Locale.ROOT);
        if (!"HOTSPOT".equals(normalized) && !"TV".equals(normalized)) {
            throw new ApiException("serviceType must be HOTSPOT or TV", HttpStatus.BAD_REQUEST);
        }
        return normalized;
    }

    @Transactional(readOnly = true)
    public List<NetPackageResponse> getAll() {
        return netPackageRepository.findAll(scopeSpec())
                .stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

 
    /** Product filter for the public catalog: HOTSPOT (default) | TV | ALL. */
    public static final String PRODUCT_ALL = "ALL";

    /**
     * Anonymous captive-portal catalog (#17): one tenant's active packages of the
     * requested product, optionally one duration category, as the slim public DTO.
     * <p>
     * {@code companyId == null} is reached either when the operator explicitly turned
     * on {@code hotspot.public-packages.allow-unscoped=true} or when a SYSADMIN
     * unscoped view is requested. It lists every tenant.
     * <p>
     * Defense-in-depth: first query enforces {@code is_approved = true} (the new
     * approval workflow introduced alongside multi-tenancy). If that returns 0 rows
     * it means an operator created packages but never ran approval, the classic
     * "0 packages available" mobile symptom. We transparently retry WITHOUT the
     * approved predicate (matching the historical behaviour) and log a WARN so the
     * operator knows to either approve packages or accept the fallback.
     */
    @Transactional(readOnly = true)
    public List<PublicPackageResponse> getPublicCatalog(String companyId, String category, String product) {
        String normalizedProduct = normalizeProduct(product);
        Specification<NetPackage> base = activeSpec();
        if (companyId != null && !companyId.isBlank()) {
            base = base.and(companySpec(companyId.trim()));
        }
        if (category != null && !category.isBlank()) {
            base = base.and(categorySpec(category.trim()));
        }

        java.util.function.Predicate<NetPackage> productFilter =
                pkg -> PRODUCT_ALL.equals(normalizedProduct)
                        || NetPackageGuard.productOf(pkg).name().equals(normalizedProduct);

        java.util.function.Function<List<NetPackage>, List<PublicPackageResponse>> toResult = rows ->
                rows.stream()
                        .filter(productFilter)
                        .sorted(java.util.Comparator.comparing(NetPackage::getPrice,
                                java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                        .map(this::toPublicResponse)
                        .collect(Collectors.toList());

        List<NetPackage> approved = netPackageRepository.findAll(base.and(approvedSpec()));
        List<PublicPackageResponse> result = toResult.apply(approved);
        if (!result.isEmpty()) {
            return result;
        }

        log.warn("[PackageCatalog] Approved-only catalog returned 0 rows for companyId={}, "
                        + "category={}, product={}. Re-running without the is_approved predicate to "
                        + "restore the historical public view. Approve your net_packages rows to silence this.",
                companyId, category, product);
        List<NetPackage> withoutApproval = netPackageRepository.findAll(base);
        return toResult.apply(withoutApproval);
    }

    /** Authenticated staff list of active packages, tenant-scoped (SYSADMIN: all, or the selected tenant). */
    @Transactional(readOnly = true)
    public List<NetPackageResponse> getAllActive() {
        return netPackageRepository.findAll(scopeSpec().and(activeSpec()))
                .stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    /**
     * Tenant-scoped packages of one category.
     * <ul>
     *   <li>Admin roles (SYSADMIN, ADMIN, 01, 02; ROLE_ prefix and SUPER_ADMIN
     *       accepted): the historical default, all rows incl. inactive/unapproved
     *       (package management). {@code includeInactive=false} narrows to sellable.</li>
     *   <li>Everyone else (and anonymous): only active AND approved rows;
     *       {@code includeInactive=true} is 403.</li>
     * </ul>
     */
    @Transactional(readOnly = true)
    public List<NetPackageResponse> getByCategory(String category, Boolean includeInactive) {
        boolean admin = isPackageAdmin(scopedQueryService.getCurrentUser());
        if (Boolean.TRUE.equals(includeInactive) && !admin) {
            throw new AccessDeniedException("includeInactive requires an admin role");
        }
        boolean withInactive = includeInactive != null ? includeInactive : admin;
        Specification<NetPackage> spec = scopeSpec().and(categorySpec(category));
        if (!withInactive) {
            spec = spec.and(activeSpec()).and(approvedSpec());
        }
        return netPackageRepository.findAll(spec)
                .stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    /**
     * The packages the caller's company can sell as {@code product}, cheapest first: exactly
     * the ones {@link NetPackageGuard#requireSellable} accepts (same company, active, approved,
     * product by service_type). {@code package_category} is the duration bucket (Hourly, Daily,
     * Weekly, Monthly) and says nothing about the product, so it is not a filter here.
     */
    @Transactional(readOnly = true)
    public List<NetPackageResponse> getSellable(NetPackageGuard.Product product, NetPackageGuard.Product... more) {
        java.util.Set<NetPackageGuard.Product> products = java.util.EnumSet.of(product, more);
        return netPackageRepository.findAll(scopeSpec().and(activeSpec()).and(approvedSpec()))
                .stream()
                .filter(pkg -> products.contains(NetPackageGuard.productOf(pkg)))
                .sorted(java.util.Comparator.comparing(NetPackage::getPrice,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    /** Backward-compatible overload: role-dependent default. */
    @Transactional(readOnly = true)
    public List<NetPackageResponse> getByCategory(String category) {
        return getByCategory(category, null);
    }

    /** SYSADMIN / SUPER_ADMIN / ADMIN / 01 / 02, with or without the ROLE_ prefix. */
    static boolean isPackageAdmin(UserPrincipal user) {
        if (user == null || user.getRole() == null) {
            return false;
        }
        String role = user.getRole().trim().toUpperCase();
        if (role.startsWith("ROLE_")) {
            role = role.substring("ROLE_".length());
        }
        return role.equals("SUPER_ADMIN") || java.util.Arrays.asList(SecurityUtils.SYSTEM_OR_ADMIN_ROLES).contains(role);
    }

    @Transactional(readOnly = true)
    public List<NetPackageResponse> getActiveByCategory(String category) {
        return netPackageRepository.findAll(scopeSpec().and(categorySpec(category)).and(activeSpec()))
                .stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    private String normalizeProduct(String product) {
        if (product == null || product.isBlank()) {
            return NetPackageGuard.Product.HOTSPOT.name();
        }
        String normalized = product.trim().toUpperCase();
        if (!PRODUCT_ALL.equals(normalized)
                && !NetPackageGuard.Product.HOTSPOT.name().equals(normalized)
                && !NetPackageGuard.Product.TV.name().equals(normalized)) {
            throw new ApiException("serviceType must be HOTSPOT, TV or ALL", HttpStatus.BAD_REQUEST);
        }
        return normalized;
    }

    private PublicPackageResponse toPublicResponse(NetPackage pkg) {
        return PublicPackageResponse.builder()
                .idxno(pkg.getIdxno())
                .packageName(pkg.getPackageName())
                .companyId(pkg.getCompanyId())
                .price(pkg.getPrice() == null ? null : pkg.getPrice().setScale(2, java.math.RoundingMode.HALF_UP))
                .packageCategory(pkg.getPackageCategory())
                .serviceType(NetPackageGuard.productOf(pkg).name())
                .validityType(pkg.getValidityType())
                .validityValue(pkg.getValidityValue())
                .bandwidthType(pkg.getBandwidthType())
                .activeStatus(pkg.getActiveStatus())
                .speedDownload(pkg.getSpeedDownload())
                .speedUpload(pkg.getSpeedUpload())
                .maxDevices(pkg.getMaxDevices() != null ? pkg.getMaxDevices() : 1)
                .dataCapMb(pkg.getDataCapMb())
                .build();
    }

   
    @Transactional(readOnly = true)
    public NetPackageResponse getById(Long idxno) {
        return toResponse(findOrThrow(idxno));
    }

   
    @Transactional
    public NetPackageResponse patch(Long idxno, NetPackagePatchRequest request) {

        NetPackage pkg = findOrThrow(idxno);
   
        if (request.getPackageName() != null) {
            if (!request.getPackageName().equalsIgnoreCase(pkg.getPackageName())
                    && netPackageRepository.existsByCompanyIdAndPackageNameIgnoreCase(pkg.getCompanyId(), request.getPackageName())) {
                throw new ApiException("Package name already exists", HttpStatus.CONFLICT);
            }
            pkg.setPackageName(request.getPackageName());
        }
        if (request.getServiceType() != null && !request.getServiceType().isBlank()
                && !requestedServiceType(request.getServiceType(), null).equals(NetPackageGuard.productOf(pkg).name())) {
            // Vouchers and payments already made for this package were sold as one product.
            throw new CodedApiException("PACKAGE_SERVICE_FIXED",
                    "A package cannot be switched between Hotspot and TV. Create a new package instead.",
                    HttpStatus.CONFLICT);
        }
        if (request.getPrice() != null)          pkg.setPrice(request.getPrice());
        if (request.getPackageCategory() != null) pkg.setPackageCategory(request.getPackageCategory());
        if (request.getValidityType() != null)    pkg.setValidityType(request.getValidityType());
        if (request.getValidityValue() != null)   pkg.setValidityValue(request.getValidityValue());
        if (request.getBandwidthType() != null)   pkg.setBandwidthType(request.getBandwidthType());
        if (request.getActiveStatus() != null)    pkg.setActiveStatus(request.getActiveStatus());
        if (request.getSpeedDownload() != null)   pkg.setSpeedDownload(request.getSpeedDownload());
        if (request.getSpeedUpload() != null)     pkg.setSpeedUpload(request.getSpeedUpload());
        if (request.getEnableBurst() != null)     pkg.setEnableBurst(request.getEnableBurst());
        if (request.getRateLimit() != null)       pkg.setRateLimit(request.getRateLimit());
        if (request.getBurstLimit() != null)      pkg.setBurstLimit(request.getBurstLimit());
        if (request.getBurstThreshold() != null)  pkg.setBurstThreshold(request.getBurstThreshold());
        if (request.getBurstTime() != null)       pkg.setBurstTime(request.getBurstTime());
        if (request.getApprovedBy() != null)      pkg.setApprovedBy(request.getApprovedBy());
        if (request.getIsApproved() != null)      pkg.setIsApproved(request.getIsApproved());
        if (request.getMaxDevices() != null) {
            if (request.getMaxDevices() < 1) {
                throw new ApiException("maxDevices must be at least 1", HttpStatus.BAD_REQUEST);
            }
            pkg.setMaxDevices(request.getMaxDevices());
        }
        if (request.getIdleTimeoutSeconds() != null)        pkg.setIdleTimeoutSeconds(request.getIdleTimeoutSeconds());
        if (request.getAcctInterimIntervalSeconds() != null) pkg.setAcctInterimIntervalSeconds(request.getAcctInterimIntervalSeconds());
        if (request.getDataCapMb() != null)                 pkg.setDataCapMb(request.getDataCapMb());
        if (request.getLoginTimeWindow() != null)           pkg.setLoginTimeWindow(request.getLoginTimeWindow());
        if (request.getCompanyId() != null && !request.getCompanyId().isBlank()) {
            pkg.setCompanyId(companyAssignment.resolveForNewRecord(request.getCompanyId()));
        }

        return toResponse(netPackageRepository.save(pkg));
    }

   
    @Transactional
    public void delete(Long idxno) {
        NetPackage pkg = findOrThrow(idxno);
        netPackageRepository.delete(pkg);
    }

   
    @Transactional
    public NetPackageResponse deactivate(Long idxno) {
        NetPackage pkg = findOrThrow(idxno);
        pkg.setActiveStatus(false);
        return toResponse(netPackageRepository.save(pkg));
    }

   
    private NetPackage findOrThrow(Long idxno) {
        return netPackageRepository.findOne(scopeSpec().and(idSpec(idxno)))
                .orElseThrow(() -> new ApiException("Package not found with id: " + idxno, HttpStatus.NOT_FOUND));
    }

    /**
     * Net-package-aware row-level scope. Same ownership rule as
     * {@link NetPackageGuard#requireCompany}: when the caller has an effective company
     * scope (non-SYSADMIN, or SYSADMIN with a tenant context selected), rows are
     * visible if their {@code company_id} matches OR if it is NULL/blank (legacy
     * platform-wide packages). Without this override, the generic
     * {@link ScopedQueryService} exact-match hides every pre-multi-tenancy package
     * from tenant staff, creating an inconsistency: NetPackageGuard would accept a
     * package for sale but {@link #findOrThrow} couldn't load it.
     */
    private Specification<NetPackage> scopeSpec() {
        UserPrincipal user = scopedQueryService.getCurrentUser();
        if (user == null) {
            return (root, query, cb) -> cb.disjunction();
        }
        String effective;
        try {
            effective = scopedQueryService.resolveEffectiveCompanyScope(null);
        } catch (AccessDeniedException ex) {
            return (root, query, cb) -> cb.disjunction();
        }
        if (effective == null) {
            return (root, query, cb) -> cb.conjunction();
        }
        return companySpec(effective);
    }

    private Specification<NetPackage> idSpec(Long idxno) {
        return (root, query, cb) -> cb.equal(root.get("idxno"), idxno);
    }

    private Specification<NetPackage> activeSpec() {
        return (root, query, cb) -> cb.isTrue(root.get("activeStatus"));
    }

    private Specification<NetPackage> approvedSpec() {
        return (root, query, cb) -> cb.isTrue(root.get("isApproved"));
    }

    private Specification<NetPackage> companySpec(String companyId) {
        String normalized = companyId == null ? null : companyId.trim();
        return (root, query, cb) -> cb.or(
                cb.isNull(root.get("companyId")),
                cb.equal(cb.trim(root.get("companyId")), cb.literal("")),
                cb.equal(
                        cb.upper(cb.trim(root.get("companyId"))),
                        cb.upper(cb.literal(normalized))
                )
        );
    }

    private Specification<NetPackage> categorySpec(String category) {
        return (root, query, cb) -> cb.equal(
                cb.upper(cb.trim(root.get("packageCategory"))),
                cb.upper(cb.literal(category.trim()))
        );
    }

    private NetPackageResponse toResponse(NetPackage pkg) {
        return NetPackageResponse.builder()
                .idxno(pkg.getIdxno())
                .packageName(pkg.getPackageName())
                .companyId(pkg.getCompanyId())
                .routerScope(pkg.getRouterScope() == null ? "ALL" : pkg.getRouterScope())
                .serviceType(NetPackageGuard.productOf(pkg).name())
                .price(pkg.getPrice())
                .packageCategory(pkg.getPackageCategory())
                .validityType(pkg.getValidityType())
                .validityValue(pkg.getValidityValue())
                .bandwidthType(pkg.getBandwidthType())
                .activeStatus(pkg.getActiveStatus())
                .speedDownload(pkg.getSpeedDownload())
                .speedUpload(pkg.getSpeedUpload())
                .enableBurst(pkg.getEnableBurst())
                .rateLimit(pkg.getRateLimit())
                .burstLimit(pkg.getBurstLimit())
                .burstThreshold(pkg.getBurstThreshold())
                .burstTime(pkg.getBurstTime())
                .dateCreated(com.ikonex.ibs_api.common.util.ApiTime.fromEat(pkg.getDateCreated()))
                .createdBy(pkg.getCreatedBy())
                .approvedBy(pkg.getApprovedBy())
                .isApproved(pkg.getIsApproved())
                .maxDevices(pkg.getMaxDevices() != null ? pkg.getMaxDevices() : 1)
                .idleTimeoutSeconds(pkg.getIdleTimeoutSeconds())
                .acctInterimIntervalSeconds(pkg.getAcctInterimIntervalSeconds())
                .dataCapMb(pkg.getDataCapMb())
                .loginTimeWindow(pkg.getLoginTimeWindow())
                .build();
    }
}
