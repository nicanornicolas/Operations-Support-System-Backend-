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

@Service
@RequiredArgsConstructor
public class SystemUserService {

    private final UsersRepository systemUserRepository;
    private final RoleRepository roleRepository;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;

    public List<SystemUserResponse> getUsersExcludingRole(String excludeRoleCode) {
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
                .orElseThrow(() -> new ApiException("User not found", HttpStatus.NOT_FOUND));

        assertCanManage(user);

        if (!user.getUsername().equals(request.getUsername()) && systemUserRepository.existsByUsername(request.getUsername())) {
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        }
        if (request.getEmail() != null && !request.getEmail().equals(user.getEmail()) && systemUserRepository.existsByEmail(request.getEmail())) {
            throw new ApiException("Email already exists", HttpStatus.CONFLICT);
        }
        if (request.getPhoneNumber() != null && !request.getPhoneNumber().equals(user.getPhoneNumber()) && systemUserRepository.existsByPhoneNumber(request.getPhoneNumber())) {
            throw new ApiException("Phone number already exists", HttpStatus.CONFLICT);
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
            user.setStationId(request.getStationId());
        }
        if (request.getCompanyId() != null && !request.getCompanyId().isBlank()) {
            // Must be an existing company; non-sysadmins can only keep users in their own.
            user.setCompanyId(companyAssignment.resolveForNewRecord(request.getCompanyId()));
        }

        CustomerUser savedUser = systemUserRepository.save(user);
        Role role = roleRepository.findByRoleCode(savedUser.getRole()).orElse(null);
        return mapToResponse(savedUser, role);
    }

    @Transactional
    public SystemUserResponse assignRole(Long idxno, AssignRoleRequest request) {
        CustomerUser user = systemUserRepository.findById(idxno)
                .orElseThrow(() -> new ApiException("User not found", HttpStatus.NOT_FOUND));

        assertCanManage(user);

        Role role = roleRepository.findByRoleCode(request.getRoleCode())
                .orElseThrow(() -> new ApiException("Role not found with code: " + request.getRoleCode(), HttpStatus.BAD_REQUEST));

        user.setRole(request.getRoleCode());
        CustomerUser savedUser = systemUserRepository.save(user);
        return mapToResponse(savedUser, role);
    }

    /**
     * R-17: defense-in-depth — a caller may only manage users strictly below
     * their own role hierarchy position and never across company boundaries
     * (SYSADMIN is exempt from the company check).
     */
    private void assertCanManage(CustomerUser target) {
        com.ikonex.ibs_api.security.jwt.UserPrincipal caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller == null) {
            throw new ApiException("Authentication required", HttpStatus.FORBIDDEN);
        }
        if (!com.ikonex.ibs_api.security.SecurityUtils.canManageRole(caller.getRole(), target.getRole())) {
            throw new ApiException("Cannot manage a user with an equal or higher role", HttpStatus.FORBIDDEN);
        }
        if (!com.ikonex.ibs_api.security.SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(caller.getRole())
                && !java.util.Objects.equals(target.getCompanyId(), caller.getCompanyId())) {
            throw new ApiException("Cannot manage a user in another company", HttpStatus.FORBIDDEN);
        }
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
                .createdAt(user.getCreatedAt())
                .stationId(user.getStationId())
                .companyId(user.getCompanyId())
                .build();
    }
}
