package com.ikonex.ibs_api.security.service;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import jakarta.persistence.criteria.Predicate;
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

@Slf4j
@Service
@RequiredArgsConstructor
public class ScopedQueryService {

    private final CompanyRepository companyRepository;

    public <T> Specification<T> buildScopeSpecification(String requestedCompanyScope) {
        return buildScopeSpecification(requestedCompanyScope, null);
    }

    public <T> Specification<T> buildScopeSpecification(String requestedCompanyScope, String requestedInvestorScope) {
        UserPrincipal currentUser = getCurrentUserPrincipal();

        if (currentUser != null && !isSuperAdmin(currentUser)) {
            if (requestedCompanyScope != null && currentUser.getCompanyScope() != null
                    && !requestedCompanyScope.equals(currentUser.getCompanyScope())) {
                log.warn("RLS Violation: User '{}' requested unauthorized companyScope: {}",
                        currentUser.getUsername(), requestedCompanyScope);
                throw new AccessDeniedException("Unauthorized company scope requested.");
            }
        }

        // TODO: Enforce investorScope in Phase 2 when Investor User model exists

        return (root, query, cb) -> {
            if (currentUser == null || isSuperAdmin(currentUser)) {
                return cb.conjunction();
            }

            List<Predicate> predicates = new ArrayList<>();
            if (currentUser.getCompanyScope() != null) {
                predicates.add(cb.equal(root.get("companyId"), currentUser.getCompanyScope()));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    public <T> Specification<T> buildScopeSpecificationForUUID(UUID requestedCompanyId) {
        return buildScopeSpecificationForUUID(requestedCompanyId, null);
    }

    public <T> Specification<T> buildScopeSpecificationForUUID(UUID requestedCompanyId, UUID requestedInvestorId) {
        UserPrincipal currentUser = getCurrentUserPrincipal();

        if (currentUser != null && !isSuperAdmin(currentUser)) {
            if (requestedCompanyId != null && currentUser.getCompanyScope() != null) {
                UUID userCompanyUuid = resolveCompanyCodeToUuid(currentUser.getCompanyScope());
                if (userCompanyUuid != null && !requestedCompanyId.equals(userCompanyUuid)) {
                    log.warn("RLS Violation: User '{}' requested unauthorized companyId: {}",
                            currentUser.getUsername(), requestedCompanyId);
                    throw new AccessDeniedException("Unauthorized company scope requested.");
                }
            }
        }

        // TODO: Enforce investorId in Phase 2 when Investor User model exists

        return (root, query, cb) -> {
            if (currentUser == null || isSuperAdmin(currentUser)) {
                return cb.conjunction();
            }

            List<Predicate> predicates = new ArrayList<>();
            if (currentUser.getCompanyScope() != null) {
                UUID userCompanyUuid = resolveCompanyCodeToUuid(currentUser.getCompanyScope());
                if (userCompanyUuid != null) {
                    predicates.add(cb.equal(root.get("companyId"), userCompanyUuid));
                }
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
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

    private UserPrincipal getCurrentUserPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof UserPrincipal principal) {
            return principal;
        }
        return null;
    }
}
