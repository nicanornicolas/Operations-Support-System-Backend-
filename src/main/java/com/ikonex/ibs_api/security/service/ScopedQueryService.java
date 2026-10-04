package com.ikonex.ibs_api.security.service;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Centralized row-level-scope (RLS) Specification builder.
 * <p>
 * Both public entry points ({@link #buildScopeSpecification(String, String)} and
 * {@link #buildScopeSpecificationForUUID(UUID, UUID)}) delegate to a single shared
 * internal builder so company- and station-level filtering is applied identically
 * and any future fix lands in one place.
 * <p>
 * Failure modes are fail-closed:
 * <ul>
 *   <li>No authenticated principal → deny (returns disjunction).</li>
 *   <li>Non-super-admin with no company scope → deny.</li>
 *   <li>Non-super-admin whose companyScope is unresolvable → deny.</li>
 *   <li>Entity has a stationId attribute but the principal's String stationId
 *       cannot be coerced to the entity's type → log a warning and continue with
 *       the company filter only (rather than silently swallowing the failure).</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScopedQueryService {

    private final CompanyRepository companyRepository;

    public <T> Specification<T> buildScopeSpecification(String requestedCompanyScope) {
        return buildScopeSpecification(requestedCompanyScope, null);
    }

    public <T> Specification<T> buildScopeSpecification(String requestedCompanyScope,
                                                        String requestedInvestorScope) {
        UserPrincipal currentUser = getCurrentUser();

        if (currentUser != null && !isSuperAdmin(currentUser)) {
            if (requestedCompanyScope != null && currentUser.getCompanyScope() != null
                    && !requestedCompanyScope.equals(currentUser.getCompanyScope())) {
                log.warn("RLS Violation: User '{}' requested unauthorized companyScope: {}",
                        currentUser.getUsername(), requestedCompanyScope);
                throw new AccessDeniedException("Unauthorized company scope requested.");
            }
        }

        UUID investorScopeUuid = null;
        if (requestedInvestorScope != null) {
            try {
                investorScopeUuid = UUID.fromString(requestedInvestorScope);
            } catch (IllegalArgumentException e) {
                log.warn("Invalid investor scope UUID: {}", requestedInvestorScope);
            }
        }

        return buildScopedSpec(currentUser, false, investorScopeUuid);
    }

    public <T> Specification<T> buildScopeSpecificationForUUID(UUID requestedCompanyId) {
        return buildScopeSpecificationForUUID(requestedCompanyId, null);
    }

    public <T> Specification<T> buildScopeSpecificationForUUID(UUID requestedCompanyId,
                                                                UUID requestedInvestorId) {
        UserPrincipal currentUser = getCurrentUser();

        if (currentUser != null && !isSuperAdmin(currentUser)) {
            if (requestedCompanyId != null && currentUser.getCompanyScope() != null) {
                UUID userCompanyUuid = resolveCompanyCodeToUuid(currentUser.getCompanyScope());
                if (userCompanyUuid == null) {
                    log.warn("RLS Violation: User '{}' has unresolvable companyScope: {}",
                            currentUser.getUsername(), currentUser.getCompanyScope());
                    throw new AccessDeniedException("Unauthorized company scope requested.");
                }
                if (!requestedCompanyId.equals(userCompanyUuid)) {
                    log.warn("RLS Violation: User '{}' requested unauthorized companyId: {}",
                            currentUser.getUsername(), requestedCompanyId);
                    throw new AccessDeniedException("Unauthorized company scope requested.");
                }
            }
        }

        return buildScopedSpec(currentUser, true, requestedInvestorId);
    }

    /**
     * R-05: resolves the effective company scope for aggregate reads (reports,
     * balances, summaries) that cannot use a {@link Specification}.
     * <ul>
     *   <li>SYSADMIN → the R-02 {@code TenantContext} code when selected, else
     *       {@code null} (union, historical default).</li>
     *   <li>Any other role → their JWT company scope, rejecting any requested
     *       scope that differs (fail closed when no scope exists).</li>
     * </ul>
     *
     * @throws AccessDeniedException when the caller may not read the requested scope
     */
    public String resolveEffectiveCompanyScope(String requestedCompanyScope) {
        UserPrincipal currentUser = getCurrentUser();
        if (currentUser == null) {
            throw new AccessDeniedException("No authenticated principal.");
        }
        if (!isSuperAdmin(currentUser)) {
            if (requestedCompanyScope != null && currentUser.getCompanyScope() != null
                    && !requestedCompanyScope.equals(currentUser.getCompanyScope())) {
                log.warn("RLS Violation: User '{}' requested unauthorized companyScope: {}",
                        currentUser.getUsername(), requestedCompanyScope);
                throw new AccessDeniedException("Unauthorized company scope requested.");
            }
            if (currentUser.getCompanyScope() == null) {
                throw new AccessDeniedException("User has no company scope.");
            }
            return currentUser.getCompanyScope();
        }
        String contextCompany = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
        if (contextCompany != null && !contextCompany.isBlank()) {
            return contextCompany;
        }
        return null;
    }

    /**
     * Like {@link #resolveEffectiveCompanyScope(String)}, but a SYSADMIN's explicitly
     * requested company (e.g. a {@code ?companyId=} query parameter) wins over the
     * tenant-context header. Used by the read endpoints whose contract says
     * "SYSADMIN may choose a company"; non-SYSADMIN rules are identical.
     *
     * @throws AccessDeniedException when the caller may not read the requested scope
     */
    public String resolveRequestedCompanyScope(String requestedCompanyScope) {
        UserPrincipal currentUser = getCurrentUser();
        if (currentUser != null && isSuperAdmin(currentUser)
                && requestedCompanyScope != null && !requestedCompanyScope.isBlank()) {
            return requestedCompanyScope;
        }
        return resolveEffectiveCompanyScope(requestedCompanyScope);
    }

    /** True when the current caller is SYSADMIN / SUPER_ADMIN. */
    public boolean isCurrentUserSuperAdmin() {
        return isSuperAdmin(getCurrentUser());
    }

    /**
     * Single shared Specification builder used by both public entry points.
     *
     * @param currentUser the resolved principal (may be null)
     * @param uuidMode    {@code true} when company scope is a UUID (matched against a
     *                    UUID column); {@code false} when it's the String code (matched
     *                    against a String column, e.g. AccountPosting.companyId)
     * @param requestedInvestorScope the investor scope to filter by (may be null)
     */
    private <T> Specification<T> buildScopedSpec(UserPrincipal currentUser, boolean uuidMode, UUID requestedInvestorScope) {
        return (root, query, cb) -> {
            // Fail-closed when there is no principal at all (workers, async, cleared context).
            if (currentUser == null) {
                log.warn("RLS: no authenticated principal — denying query on {}.",
                        root.getJavaType().getSimpleName());
                return cb.disjunction();
            }
            // Super-admin bypasses all restrictions — unless a tenant context was
            // selected via R-02 (X-Company-Context header / ibs_company_context cookie).
            if (isSuperAdmin(currentUser)) {
                String contextCompany = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
                if (contextCompany != null && !contextCompany.isBlank()) {
                    List<Predicate> contextPredicates = new ArrayList<>();
                    if (uuidMode) {
                        UUID contextUuid = companyRepository.findByCode(contextCompany)
                                .map(Company::getId).orElse(null);
                        if (contextUuid == null) {
                            log.warn("RLS: SYSADMIN tenant context '{}' unresolvable on entity {} — excluding all rows.",
                                    contextCompany, root.getJavaType().getSimpleName());
                            return cb.disjunction();
                        }
                        contextPredicates.add(cb.equal(root.get("companyId"), contextUuid));
                    } else {
                        try {
                            contextPredicates.add(cb.equal(root.get("companyId"), contextCompany));
                        } catch (IllegalArgumentException ex) {
                            log.warn("RLS: SYSADMIN tenant context ignored — entity {} has no companyId attribute.",
                                    root.getJavaType().getSimpleName());
                        }
                    }
                    if (!contextPredicates.isEmpty()) {
                        return cb.and(contextPredicates.toArray(new Predicate[0]));
                    }
                }
                return cb.conjunction();
            }
            // Non-super-admin must have a company scope; deny otherwise.
            if (currentUser.getCompanyScope() == null) {
                log.warn("RLS: user '{}' has no companyScope — denying query on {}.",
                        currentUser.getUsername(), root.getJavaType().getSimpleName());
                return cb.disjunction();
            }

            List<Predicate> predicates = new ArrayList<>();

            if (uuidMode) {
                UUID userCompanyUuid = resolveCompanyCodeToUuid(currentUser.getCompanyScope());
                if (userCompanyUuid == null) {
                    log.warn("RLS: user '{}' has unresolvable companyScope '{}' — denying query on {}.",
                            currentUser.getUsername(), currentUser.getCompanyScope(),
                            root.getJavaType().getSimpleName());
                    return cb.disjunction();
                }
                predicates.add(cb.equal(root.get("companyId"), userCompanyUuid));
            } else {
                predicates.add(cb.equal(root.get("companyId"), currentUser.getCompanyScope()));
            }

            // Station-level filter is applied identically in both modes.
            addStationPredicateIfApplicable(root, cb, currentUser, predicates);

            // Investor-level filter
            addInvestorPredicateIfApplicable(root, cb, currentUser, requestedInvestorScope, predicates);

            // Region-level filter
            addRegionPredicateIfApplicable(root, cb, currentUser, predicates);

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private <T> void addStationPredicateIfApplicable(Root<T> root, CriteriaBuilder cb,
                                                      UserPrincipal currentUser,
                                                      List<Predicate> predicates) {
        if (currentUser.getStationId() == null) {
            return;
        }
        Path<?> stationPath;
        try {
            stationPath = root.get("stationId");
        } catch (IllegalArgumentException ex) {
            // Entity has no stationId attribute — nothing to filter on.
            log.debug("RLS: entity {} has no stationId attribute — not applicable.",
                    root.getJavaType().getSimpleName());
            return;
        }
        Object typedValue = coerceStationId(currentUser.getStationId(), stationPath.getJavaType());
        if (typedValue == null) {
            // Type mismatch is logged so it can be detected, but the predicate is skipped —
            // the company filter still applies. This avoids a worst-case "no station filter
            // AND no company filter" fail-open.
            log.warn("RLS: could not coerce stationId '{}' to {} for user '{}' on entity {} — "
                            + "station filter skipped (company filter still applied).",
                    currentUser.getStationId(), stationPath.getJavaType(),
                    currentUser.getUsername(), root.getJavaType().getSimpleName());
            return;
        }
        predicates.add(cb.equal(stationPath, typedValue));
    }

    private <T> void addInvestorPredicateIfApplicable(Root<T> root, CriteriaBuilder cb,
                                                      UserPrincipal currentUser,
                                                      UUID requestedInvestorScope,
                                                      List<Predicate> predicates) {
        UUID effectiveInvestorScope = requestedInvestorScope != null ? requestedInvestorScope : currentUser.getInvestorScope();
        if (effectiveInvestorScope == null) {
            return;
        }
        try {
            predicates.add(cb.equal(root.get("investorId"), effectiveInvestorScope));
        } catch (IllegalArgumentException ex) {
            log.debug("RLS: entity {} has no investorId attribute — not applicable.",
                    root.getJavaType().getSimpleName());
        }
    }

    private <T> void addRegionPredicateIfApplicable(Root<T> root, CriteriaBuilder cb,
                                                    UserPrincipal currentUser,
                                                    List<Predicate> predicates) {
        if (currentUser.getRegionScope() == null) {
            return;
        }
        try {
            predicates.add(cb.equal(root.get("regionId"), currentUser.getRegionScope()));
        } catch (IllegalArgumentException ex) {
            log.debug("RLS: entity {} has no regionId attribute — not applicable.",
                    root.getJavaType().getSimpleName());
        }
    }

    /**
     * Coerces the principal's String stationId to the entity's column type. Returns
     * {@code null} if the value cannot be coerced (caller treats this as a soft skip).
     */
    private Object coerceStationId(String raw, Class<?> targetType) {
        if (targetType == null) {
            return raw;
        }
        try {
            if (Long.class.equals(targetType) || long.class.equals(targetType)) {
                return Long.valueOf(raw);
            }
            if (UUID.class.equals(targetType)) {
                return UUID.fromString(raw);
            }
            if (String.class.equals(targetType)) {
                return raw;
            }
            // Unknown type — let JPA attempt the binding itself; if it fails the
            // exception will be logged one level up by Spring/Hibernate.
            return raw;
        } catch (IllegalArgumentException ex) {
            // Covers both NumberFormatException and IllegalArgumentException from UUID.fromString.
            return null;
        }
    }

    private UUID resolveCompanyCodeToUuid(String companyCode) {
        return companyRepository.findByCode(companyCode)
                .map(Company::getId)
                .orElse(null);
    }

    private boolean isSuperAdmin(UserPrincipal user) {
        if (user == null) {
            return false;
        }
        String role = user.getRole();
        if (role == null) {
            return false;
        }
        String upper = role.toUpperCase();
        return upper.equals("SUPER_ADMIN") || upper.equals("SYSADMIN")
                || upper.equals("ROLE_SUPER_ADMIN") || upper.equals("ROLE_SYSADMIN");
    }

    public UserPrincipal getCurrentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof UserPrincipal principal) {
            return principal;
        }
        return null;
    }
}
