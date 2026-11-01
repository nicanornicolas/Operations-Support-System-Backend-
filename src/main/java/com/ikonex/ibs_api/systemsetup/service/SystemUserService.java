package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.systemsetup.dto.SystemUserResponse;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import com.ikonex.ibs_api.systemsetup.repository.UsersRepository;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.ikonex.ibs_api.systemsetup.dto.UpdateSystemUserRequest;
import com.ikonex.ibs_api.systemsetup.dto.AssignRoleRequest;
import com.ikonex.ibs_api.common.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.password.PasswordEncoder;
import com.ikonex.ibs_api.systemsetup.dto.CreateSystemUserRequest;
import com.ikonex.ibs_api.systemsetup.dto.SystemUserPatchRequest;
import java.time.LocalDateTime;
import com.ikonex.ibs_api.systemsetup.RoleCodes;
import com.ikonex.ibs_api.common.exception.CodedApiException;

@Service
@RequiredArgsConstructor
public class SystemUserService {

    private final UsersRepository systemUserRepository;
    private final RoleRepository roleRepository;
    private final com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository roleAssignableRepository;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;
    private final com.ikonex.ibs_api.domain.investor.repository.InvestorRepository investorRepository;
    private final PasswordEncoder passwordEncoder;

    /** Welcome email to new accounts; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.notification.staffalerts.StaffAlertService staffAlerts;

    /** Reads which investors a company is linked to; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @Transactional(readOnly = true)
    public Page<SystemUserResponse> listUsers(String query, String roleCode, Boolean active, int page, int size) {
        return listUsers(query, roleCode, active, page, size, null);
    }

    /**
     * @param sysadminCompany a SYSADMIN with this company selected: its accounts, and the
     *                        Network Partner logins of the investors linked to it. Those
     *                        logins belong to no company, so the caller reads in platform
     *                        scope and narrows here. Null for everyone else.
     */
    @Transactional(readOnly = true)
    public Page<SystemUserResponse> listUsers(String query, String roleCode, Boolean active, int page, int size,
                                              String sysadminCompany) {
        requireStaffReader();
        var scope = com.ikonex.ibs_api.security.SecurityUtils.currentDataScope();
        Specification<CustomerUser> spec = (root, cq, cb) -> cb.notEqual(root.get("role"), "05");
        if (query != null && !query.isBlank()) {
            String pattern = "%" + query.trim().toLowerCase(java.util.Locale.ROOT) + "%";
            spec = spec.and((root, cq, cb) -> cb.or(cb.like(cb.lower(root.get("username")), pattern),
                    cb.like(cb.lower(root.get("firstname")), pattern), cb.like(cb.lower(root.get("email")), pattern),
                    cb.like(cb.lower(root.get("phoneNumber")), pattern)));
        }
        if (roleCode != null && !roleCode.isBlank()) spec = spec.and((r, q, cb) -> cb.equal(r.get("role"), RoleCodes.normalizeOrOriginal(roleCode)));
        if (active != null) spec = spec.and((r, q, cb) -> cb.equal(r.get("isActive"), active));
        if (sysadminCompany != null && com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin()) {
            List<java.util.UUID> linked = investorsLinkedTo(sysadminCompany);
            spec = spec.and((r, q, cb) -> linked.isEmpty()
                    ? cb.equal(r.get("companyId"), sysadminCompany)
                    : cb.or(cb.equal(r.get("companyId"), sysadminCompany),
                            cb.and(cb.equal(r.get("role"), "04"), r.get("investorId").in(linked))));
        } else if (scope.level() == com.ikonex.ibs_api.security.SecurityUtils.ScopeLevel.COMPANY)
            spec = spec.and((r, q, cb) -> cb.equal(r.get("companyId"), scope.companyId()));
        else if (scope.level() == com.ikonex.ibs_api.security.SecurityUtils.ScopeLevel.STATION)
            spec = spec.and((r, q, cb) -> cb.and(cb.equal(r.get("companyId"), scope.companyId()), cb.equal(r.get("stationId"), scope.stationId())));
        else if (scope.level() == com.ikonex.ibs_api.security.SecurityUtils.ScopeLevel.NONE)
            spec = spec.and((r, q, cb) -> cb.disjunction());
        Page<CustomerUser> users = systemUserRepository.findAll(spec, PageRequest.of(page, size, Sort.by("idxno").descending()));
        Map<String, Role> roles = roleRepository.findAll().stream().collect(Collectors.toMap(Role::getRoleCode, r -> r));
        return users.map(user -> mapToResponse(user, roles.get(user.getRole())));
    }

    /** The investors linked to a company (by its code) and not unlinked. */
    private List<java.util.UUID> investorsLinkedTo(String companyCode) {
        if (jdbcTemplate == null) {
            return List.of();
        }
        return jdbcTemplate.query("""
                SELECT ci.investor_id FROM company_investors ci JOIN companies c ON c.id = ci.tenant_id
                 WHERE c.code = ? AND ci.status = 'ACTIVE'
                """, (rs, n) -> rs.getObject(1, java.util.UUID.class), companyCode);
    }

    @Transactional(readOnly = true)
    public SystemUserResponse getUser(Long id) {
        requireStaffReader();
        CustomerUser user = systemUserRepository.findById(id).orElseThrow(() -> coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ENTITY_NOT_FOUND, "System user not found", HttpStatus.NOT_FOUND));
        assertStaffTarget(user);
        assertInScope(user);
        return mapToResponse(user, roleRepository.findByRoleCode(user.getRole()).orElse(null));
    }

    @Transactional
    public SystemUserResponse createUser(CreateSystemUserRequest request) {
        if (systemUserRepository.existsByUsername(request.getUsername())) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.USERNAME_ALREADY_EXISTS, "Username already exists", HttpStatus.CONFLICT);
        if (request.getEmail() != null && systemUserRepository.existsByEmail(request.getEmail())) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.EMAIL_ALREADY_EXISTS, "Email already exists", HttpStatus.CONFLICT);
        if (request.getPhoneNumber() != null && systemUserRepository.existsByPhoneNumber(request.getPhoneNumber())) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.PHONE_ALREADY_EXISTS, "Phone number already exists", HttpStatus.CONFLICT);
        String canonicalRole = RoleCodes.normalize(request.getRole()).orElseThrow(() -> new ApiException("Role not found", HttpStatus.BAD_REQUEST));
        if ("SYSADMIN".equals(canonicalRole)) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ROLE_ELEVATION_FORBIDDEN, "SYSADMIN accounts must be created through the dedicated system-admin flow", HttpStatus.FORBIDDEN);
        if ("05".equals(canonicalRole)) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ROLE_ELEVATION_FORBIDDEN, "Customer accounts must be created through customer management", HttpStatus.FORBIDDEN);
        Role role = roleRepository.findByRoleCode(canonicalRole).orElseThrow(() -> new ApiException("Role not found", HttpStatus.BAD_REQUEST));
        var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller == null) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ACCESS_DENIED, "Authentication required", HttpStatus.FORBIDDEN);
        String companyId;
        // Investors are global parties (OQ-V4): a SYSADMIN may create one without a company.
        if ("04".equals(canonicalRole) && (request.getCompanyId() == null || request.getCompanyId().isBlank())) {
            companyId = null;
        } else {
            companyId = resolveCompanyAssignment(request.getCompanyId());
            assertCompanyAssignmentAllowed(companyId);
        }
        String stationId = request.getStationId();
        if (!com.ikonex.ibs_api.security.SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(caller.getRole())) {
            if (!java.util.Objects.equals(companyId, caller.getCompanyId())) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.CROSS_COMPANY_FORBIDDEN, "Cannot create a user in another company", HttpStatus.FORBIDDEN);
            if (caller.getStationId() != null && !caller.getStationId().isBlank()
                    && request.getStationId() != null && !java.util.Objects.equals(request.getStationId(), caller.getStationId()))
                throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.STATION_BOUNDARY, "Cannot create a user in another station", HttpStatus.FORBIDDEN);
            assertRoleAssignable(caller.getRole(), role.getRoleCode());
            if (caller.getStationId() != null && !caller.getStationId().isBlank()) stationId = caller.getStationId();
        } else {
            assertRoleAssignable(caller.getRole(), role.getRoleCode());
        }
        java.util.UUID investorId = resolveInvestorLinkage(canonicalRole, request.getInvestorId());
        CustomerUser user = CustomerUser.builder().username(request.getUsername().trim()).userid(java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 20))
                .password(passwordEncoder.encode(request.getPassword())).role(role.getRoleCode()).firstname(request.getFname().trim())
                .middleName(clean(request.getMiddleName())).otherName(clean(request.getOtherName())).email(clean(request.getEmail()))
                .phoneNumber(clean(request.getPhoneNumber())).isActive(request.getIsactive() == null || request.getIsactive())
                .canLogin(request.getCanLogin() == null || request.getCanLogin()).stationId(clean(stationId)).companyId(companyId)
                .investorId(investorId).build();
        CustomerUser saved = systemUserRepository.save(user);
        if (staffAlerts != null) {
            // sent once the account is committed
            staffAlerts.welcome(saved.getIdxno(), saved.getUsername(), saved.getFirstname(), saved.getEmail(),
                    companyId, role.getName());
        }
        return mapToResponse(saved, role);
    }

    @Transactional
    public SystemUserResponse patchUser(Long id, SystemUserPatchRequest request) {
        CustomerUser user = systemUserRepository.findById(id).orElseThrow(() -> coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ENTITY_NOT_FOUND, "System user not found", HttpStatus.NOT_FOUND));
        assertStaffTarget(user);
        assertCanManage(user);
        if (request.getUsername() != null && !request.getUsername().equals(user.getUsername()) && systemUserRepository.existsByUsername(request.getUsername())) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.USERNAME_ALREADY_EXISTS, "Username already exists", HttpStatus.CONFLICT);
        if (request.getEmail() != null && !request.getEmail().equals(user.getEmail()) && systemUserRepository.existsByEmail(request.getEmail())) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.EMAIL_ALREADY_EXISTS, "Email already exists", HttpStatus.CONFLICT);
        if (request.getPhoneNumber() != null && !request.getPhoneNumber().equals(user.getPhoneNumber()) && systemUserRepository.existsByPhoneNumber(request.getPhoneNumber())) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.PHONE_ALREADY_EXISTS, "Phone number already exists", HttpStatus.CONFLICT);
        if (request.getUsername() != null) user.setUsername(request.getUsername().trim());
        if (request.getFname() != null) user.setFname(request.getFname().trim());
        if (request.getMiddleName() != null) user.setMiddleName(clean(request.getMiddleName()));
        if (request.getOtherName() != null) user.setOtherName(clean(request.getOtherName()));
        if (request.getEmail() != null) user.setEmail(clean(request.getEmail()));
        if (request.getPhoneNumber() != null) user.setPhoneNumber(clean(request.getPhoneNumber()));
        if (request.getIsactive() != null) user.setIsactive(request.getIsactive());
        if (request.getCanLogin() != null) user.setCanLogin(request.getCanLogin());
        if (request.getStationId() != null) {
            assertStationAssignmentAllowed(request.getStationId());
            user.setStationId(clean(request.getStationId()));
        }
        if (request.getCompanyId() != null) {
            String requestedCompany = resolveCompanyAssignment(request.getCompanyId());
            assertCompanyAssignmentAllowed(requestedCompany);
            user.setCompanyId(requestedCompany);
        }
        if (request.getRole() != null) {
            String canonicalRole = RoleCodes.normalize(request.getRole()).orElseThrow(() -> new ApiException("Role not found", HttpStatus.BAD_REQUEST));
            if ("05".equals(canonicalRole)) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ROLE_ELEVATION_FORBIDDEN, "Customer accounts cannot be assigned through system user management", HttpStatus.FORBIDDEN);
            Role role = roleRepository.findByRoleCode(canonicalRole).orElseThrow(() -> new ApiException("Role not found", HttpStatus.BAD_REQUEST));
            var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
            if (caller == null) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ACCESS_DENIED, "Authentication required", HttpStatus.FORBIDDEN);
            assertRoleAssignable(caller.getRole(), role.getRoleCode());
            user.setRole(role.getRoleCode());
        }
        CustomerUser saved = systemUserRepository.save(user);
        return mapToResponse(saved, roleRepository.findByRoleCode(saved.getRole()).orElse(null));
    }

    @Transactional
    public void deleteUser(Long id) {
        CustomerUser user = systemUserRepository.findById(id).orElseThrow(() -> coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ENTITY_NOT_FOUND, "System user not found", HttpStatus.NOT_FOUND));
        assertStaffTarget(user);
        assertCanManage(user);
        user.setDeletedAt(LocalDateTime.now());
        user.setIsactive(false);
        user.setCanLogin(false);
        systemUserRepository.save(user);
    }

    /** Clears the lock set after repeated wrong passwords. The password is not changed. */
    @Transactional
    public SystemUserResponse unlockUser(Long id) {
        CustomerUser user = manageableAccount(id);
        user.setAccountLocked(false);
        user.setFailedLoginAttempts(0);
        systemUserRepository.save(user);
        return mapToResponse(user, roleRepository.findByRoleCode(user.getRole()).orElse(null));
    }

    /** An administrator sets a new password for an account they may manage; this also clears a lock. */
    @Transactional
    public SystemUserResponse resetPassword(Long id, String newPassword) {
        CustomerUser user = manageableAccount(id);
        var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller != null && caller.getUsername() != null && caller.getUsername().equalsIgnoreCase(user.getUsername())) {
            throw new ApiException("Use \"Change my password\" for your own account", HttpStatus.BAD_REQUEST);
        }
        user.setPassword(passwordEncoder.encode(newPassword));
        user.setAccountLocked(false);
        user.setFailedLoginAttempts(0);
        systemUserRepository.save(user);
        return mapToResponse(user, roleRepository.findByRoleCode(user.getRole()).orElse(null));
    }

    private CustomerUser manageableAccount(Long id) {
        CustomerUser user = systemUserRepository.findById(id).orElseThrow(() -> coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ENTITY_NOT_FOUND, "System user not found", HttpStatus.NOT_FOUND));
        assertStaffTarget(user);
        assertCanManage(user);
        return user;
    }

    private static String clean(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private void assertStationAssignmentAllowed(String stationId) {
        var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller != null && !com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin(caller)
                && caller.getStationId() != null && !caller.getStationId().isBlank()
                && !java.util.Objects.equals(stationId, caller.getStationId()))
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.STATION_BOUNDARY, "Cannot assign a user to another station", HttpStatus.FORBIDDEN);
    }
    private void assertInScope(CustomerUser target) {
        var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller == null) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ACCESS_DENIED, "Authentication required", HttpStatus.FORBIDDEN);
        assertTargetWithinCurrentScope(target);
    }

    public List<SystemUserResponse> getUsersExcludingRole(String excludeRoleCode) {
        requireStaffReader();
        Map<String, Role> rolesMap = roleRepository.findAll()
                .stream()
                .collect(Collectors.toMap(Role::getRoleCode, r -> r));

        // Company admins see their company's users; platform admins all (or the selected company).
        com.ikonex.ibs_api.security.SecurityUtils.DataScope scope =
                com.ikonex.ibs_api.security.SecurityUtils.currentDataScope();
        List<CustomerUser> users = switch (scope.level()) {
            case ALL -> systemUserRepository.findAllExcludingRoleCode(excludeRoleCode);
            case COMPANY -> systemUserRepository.findAllExcludingRoleCodeAndCompanyId(excludeRoleCode, scope.companyId());
            case STATION -> systemUserRepository.findAllExcludingRoleCodeAndStationIdAndCompanyId(
                    excludeRoleCode, scope.stationId(), scope.companyId());
            case NONE -> java.util.Collections.emptyList();
        };

        return users.stream()
                .map(user -> {
                    Role role = rolesMap.get(user.getRole());
                    return mapToResponse(user, role);
                })
                .collect(Collectors.toList());
    }

    @Transactional
    public SystemUserResponse updateSystemUser(Long idxno, UpdateSystemUserRequest request) {
        CustomerUser user = systemUserRepository.findById(idxno)
                .orElseThrow(() -> coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ENTITY_NOT_FOUND, "User not found", HttpStatus.NOT_FOUND));

        assertStaffTarget(user);
        assertCanManage(user);

        if (!user.getUsername().equals(request.getUsername()) && systemUserRepository.existsByUsername(request.getUsername())) {
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.USERNAME_ALREADY_EXISTS, "Username already exists", HttpStatus.CONFLICT);
        }
        if (request.getEmail() != null && !request.getEmail().equals(user.getEmail()) && systemUserRepository.existsByEmail(request.getEmail())) {
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.EMAIL_ALREADY_EXISTS, "Email already exists", HttpStatus.CONFLICT);
        }
        if (request.getPhoneNumber() != null && !request.getPhoneNumber().equals(user.getPhoneNumber()) && systemUserRepository.existsByPhoneNumber(request.getPhoneNumber())) {
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.PHONE_ALREADY_EXISTS, "Phone number already exists", HttpStatus.CONFLICT);
        }

        user.setUsername(request.getUsername());
        user.setFname(request.getFname());
        user.setMiddleName(request.getMiddleName());
        user.setOtherName(request.getOtherName());
        user.setEmail(request.getEmail());
        user.setPhoneNumber(request.getPhoneNumber());
        if (request.getIsactive() != null) {
            user.setIsactive(request.getIsactive());
        }
        if (request.getCanLogin() != null) {
            user.setCanLogin(request.getCanLogin());
        }
        if (request.getStationId() != null) {
            assertStationAssignmentAllowed(request.getStationId());
            user.setStationId(request.getStationId());
        }
        if (request.getCompanyId() != null && !request.getCompanyId().isBlank()) {
            // Must be an existing company; non-sysadmins can only keep users in their own.
            String requestedCompany = resolveCompanyAssignment(request.getCompanyId());
            assertCompanyAssignmentAllowed(requestedCompany);
            user.setCompanyId(requestedCompany);
        }

        CustomerUser savedUser = systemUserRepository.save(user);
        Role role = roleRepository.findByRoleCode(savedUser.getRole()).orElse(null);
        return mapToResponse(savedUser, role);
    }

    @Transactional
    public SystemUserResponse assignRole(Long idxno, AssignRoleRequest request) {
        CustomerUser user = systemUserRepository.findById(idxno)
                .orElseThrow(() -> coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ENTITY_NOT_FOUND, "User not found", HttpStatus.NOT_FOUND));

        assertStaffTarget(user);
        assertCanManage(user);

        String canonicalRole = RoleCodes.normalize(request.getRoleCode()).orElseThrow(() -> new ApiException("Role not found", HttpStatus.BAD_REQUEST));
        if ("05".equals(canonicalRole)) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ROLE_ELEVATION_FORBIDDEN, "Customer accounts cannot be assigned through system user management", HttpStatus.FORBIDDEN);
        Role role = roleRepository.findByRoleCode(canonicalRole)
                .orElseThrow(() -> new ApiException("Role not found with code: " + canonicalRole, HttpStatus.BAD_REQUEST));
        var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller == null) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ACCESS_DENIED, "Authentication required", HttpStatus.FORBIDDEN);
        assertRoleAssignable(caller.getRole(), canonicalRole);

        user.setRole(canonicalRole);
        // an account that stops being an investor's login must not keep that investor's scope
        if (!"04".equals(canonicalRole)) {
            user.setInvestorId(null);
        }
        CustomerUser savedUser = systemUserRepository.save(user);
        return mapToResponse(savedUser, role);
    }

    /**
     * OQ-V4: SYSADMIN-only relink of a Network Partner (role 04) user to an investor party.
     * The investor must already exist in an agreement or router-ownership row.
     */
    @Transactional
    public SystemUserResponse linkInvestor(Long idxno, com.ikonex.ibs_api.systemsetup.dto.LinkInvestorRequest request) {
        var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller == null || !com.ikonex.ibs_api.security.SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(caller.getRole())) {
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ACCESS_DENIED, "Only SYSADMIN may link investors", HttpStatus.FORBIDDEN);
        }
        CustomerUser user = systemUserRepository.findById(idxno)
                .orElseThrow(() -> coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ENTITY_NOT_FOUND, "System user not found", HttpStatus.NOT_FOUND));
        assertStaffTarget(user);
        if (!"04".equals(user.getRole()) && !"INVESTOR".equalsIgnoreCase(user.getRole())) {
            throw new ApiException("Investor linkage only applies to the INVESTOR role", HttpStatus.BAD_REQUEST);
        }
        assertInvestorExists(request.investorId());
        user.setInvestorId(request.investorId());
        CustomerUser saved = systemUserRepository.save(user);
        return mapToResponse(saved, roleRepository.findByRoleCode(saved.getRole()).orElse(null));
    }

    /** Investor linkage (OQ-V4): only the INVESTOR role carries it, and the party must exist. */
    private java.util.UUID resolveInvestorLinkage(String canonicalRole, java.util.UUID requestedInvestorId) {
        boolean investorRole = "04".equals(canonicalRole) || "INVESTOR".equalsIgnoreCase(canonicalRole);
        if (!investorRole) {
            if (requestedInvestorId != null) {
                throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ROLE_ELEVATION_FORBIDDEN,
                        "Investor linkage only applies to the INVESTOR role", HttpStatus.FORBIDDEN);
            }
            return null;
        }
        if (requestedInvestorId == null) {
            throw new ApiException("investorId is required when creating an INVESTOR user", HttpStatus.BAD_REQUEST);
        }
        assertInvestorExists(requestedInvestorId);
        return requestedInvestorId;
    }

    private void assertInvestorExists(java.util.UUID investorId) {
        // the register decides; an investor needs no agreement or router yet to get a login
        if (!investorRepository.existsByIdAndStatus(investorId, com.ikonex.ibs_api.domain.investor.entity.Investor.ACTIVE)) {
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ENTITY_NOT_FOUND,
                    "Investor not found in the register. Register the investor first (Finance > Investors).", HttpStatus.NOT_FOUND);
        }
    }

    /**
     * D-RB5: a caller may manage a user only when the target's role is in the caller's
     * {@code role_assignable} matrix (no rank hierarchy), and never across company
     * boundaries (SYSADMIN is exempt from the company check).
     */
    private void assertCanManage(CustomerUser target) {
        com.ikonex.ibs_api.security.jwt.UserPrincipal caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller == null) {
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ACCESS_DENIED, "Authentication required", HttpStatus.FORBIDDEN);
        }
        assertRoleAssignable(caller.getRole(), target.getRole());
        assertTargetWithinCurrentScope(target);
    }

    private void assertStaffTarget(CustomerUser target) {
        if ("05".equals(target.getRole())) {
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ENTITY_NOT_FOUND,
                    "System user not found", HttpStatus.NOT_FOUND);
        }
    }

    private void assertTargetWithinCurrentScope(CustomerUser target) {
        var scope = com.ikonex.ibs_api.security.SecurityUtils.currentDataScope();
        if (scope.level() == com.ikonex.ibs_api.security.SecurityUtils.ScopeLevel.NONE)
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ACCESS_DENIED, "System user access denied", HttpStatus.FORBIDDEN);
        if (scope.level() == com.ikonex.ibs_api.security.SecurityUtils.ScopeLevel.COMPANY
                && !java.util.Objects.equals(target.getCompanyId(), scope.companyId()))
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.CROSS_COMPANY_FORBIDDEN, "Cannot access a user outside the selected company", HttpStatus.FORBIDDEN);
        if (scope.level() == com.ikonex.ibs_api.security.SecurityUtils.ScopeLevel.STATION) {
            if (!java.util.Objects.equals(target.getCompanyId(), scope.companyId()))
                throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.CROSS_COMPANY_FORBIDDEN, "Cannot access a user in another company", HttpStatus.FORBIDDEN);
            if (!java.util.Objects.equals(target.getStationId(), scope.stationId()))
                throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.STATION_BOUNDARY, "Cannot access a user in another station", HttpStatus.FORBIDDEN);
        }
    }

    private void requireStaffReader() {
        var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller == null || !java.util.Set.of("SYSADMIN", "ADMIN", "01", "02", "03")
                .contains(caller.getRole() == null ? "" : caller.getRole().trim().toUpperCase(java.util.Locale.ROOT)))
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ACCESS_DENIED, "Staff directory access denied", HttpStatus.FORBIDDEN);
    }

    private void assertRoleAssignable(String assignerRole, String targetRole) {
        if (!roleAssignableRepository.isAssignable(assignerRole, targetRole)) {
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ROLE_ELEVATION_FORBIDDEN, "Role assignment is not permitted", HttpStatus.FORBIDDEN);
        }
    }

    private void assertCompanyAssignmentAllowed(String companyId) {
        var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller == null) throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ACCESS_DENIED, "Authentication required", HttpStatus.FORBIDDEN);
        var scope = com.ikonex.ibs_api.security.SecurityUtils.currentDataScope();
        if (scope.level() == com.ikonex.ibs_api.security.SecurityUtils.ScopeLevel.NONE)
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.ACCESS_DENIED, "Company assignment denied", HttpStatus.FORBIDDEN);
        if (scope.level() == com.ikonex.ibs_api.security.SecurityUtils.ScopeLevel.COMPANY
                && !java.util.Objects.equals(companyId, scope.companyId()))
            throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.CROSS_COMPANY_FORBIDDEN, "Cannot assign a user to another company", HttpStatus.FORBIDDEN);
    }

    private String resolveCompanyAssignment(String requestedCompany) {
        try {
            return companyAssignment.resolveForNewRecord(requestedCompany);
        } catch (ApiException ex) {
            if (ex.getStatus() == HttpStatus.FORBIDDEN) {
                throw coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode.CROSS_COMPANY_FORBIDDEN, "Cannot assign a user to another company", HttpStatus.FORBIDDEN);
            }
            throw ex;
        }
    }

    private static CodedApiException coded(com.ikonex.ibs_api.systemsetup.SystemUserErrorCode code, String message, HttpStatus status) {
        return new CodedApiException(code.value(), message, status);
    }

    private SystemUserResponse mapToResponse(CustomerUser user, Role role) {
        return SystemUserResponse.builder()
                .idxno(user.getIdxno())
                .username(user.getUsername())
                .userId(user.getUserId())
                .role(user.getRole())
                .roleName(role != null ? role.getName() : null)
                .roleDescription(role != null ? role.getDescription() : null)
                .fname(user.getFname())
                .middleName(user.getMiddleName())
                .otherName(user.getOtherName())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .phoneNumber(user.getPhoneNumber())
                .isactive(user.getIsactive())
                .canLogin(user.getCanLogin())
                .accountLocked(Boolean.TRUE.equals(user.getAccountLocked()))
                .createdAt(user.getCreatedAt())
                .stationId(user.getStationId())
                .companyId(user.getCompanyId())
                .investorId(user.getInvestorId())
                .build();
    }
}
