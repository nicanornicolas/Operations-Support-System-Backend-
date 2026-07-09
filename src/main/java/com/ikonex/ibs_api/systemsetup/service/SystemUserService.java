package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.systemsetup.dto.SystemUserResponse;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.entity.SystemUser;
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

    public List<SystemUserResponse> getUsersExcludingRole(String excludeRoleCode) {
        Map<String, Role> rolesMap = roleRepository.findAll()
                .stream()
                .collect(Collectors.toMap(Role::getRoleCode, r -> r));

        List<SystemUser> users;
        if (!com.ikonex.ibs_api.security.SecurityUtils.isSystemOrAdmin()) {
            com.ikonex.ibs_api.security.jwt.UserPrincipal user = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
            if (user != null && user.getStationId() != null && user.getCompanyId() != null) {
                users = systemUserRepository.findAllExcludingRoleCodeAndStationIdAndCompanyId(excludeRoleCode, user.getStationId(), user.getCompanyId());
            } else {
                users = systemUserRepository.findAllExcludingRoleCode(excludeRoleCode);
            }
        } else {
            users = systemUserRepository.findAllExcludingRoleCode(excludeRoleCode);
        }

        return users.stream()
                .map(user -> {
                    Role role = rolesMap.get(user.getRole());
                    return mapToResponse(user, role);
                })
                .collect(Collectors.toList());
    }

    @Transactional
    public SystemUserResponse updateSystemUser(Long idxno, UpdateSystemUserRequest request) {
        SystemUser user = systemUserRepository.findById(idxno)
                .orElseThrow(() -> new ApiException("User not found", HttpStatus.NOT_FOUND));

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
        if (request.getCompanyId() != null) {
            user.setCompanyId(request.getCompanyId());
        }

        SystemUser savedUser = systemUserRepository.save(user);
        Role role = roleRepository.findByRoleCode(savedUser.getRole()).orElse(null);
        return mapToResponse(savedUser, role);
    }

    @Transactional
    public SystemUserResponse assignRole(Long idxno, AssignRoleRequest request) {
        SystemUser user = systemUserRepository.findById(idxno)
                .orElseThrow(() -> new ApiException("User not found", HttpStatus.NOT_FOUND));

        Role role = roleRepository.findByRoleCode(request.getRoleCode())
                .orElseThrow(() -> new ApiException("Role not found with code: " + request.getRoleCode(), HttpStatus.BAD_REQUEST));

        user.setRole(request.getRoleCode());
        SystemUser savedUser = systemUserRepository.save(user);
        return mapToResponse(savedUser, role);
    }

    private SystemUserResponse mapToResponse(SystemUser user, Role role) {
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

/*
package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.systemsetup.dto.SystemUserResponse;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import com.ikonex.ibs_api.systemsetup.repository.UsersRepository;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SystemUserService {

    private final UsersRepository systemUserRepository;
    private final RoleRepository roleRepository;

  
    public List<SystemUserResponse> getUsersExcludingRole(String excludeRoleCode) {

       
        Map<String, Role> rolesMap = roleRepository.findAll()
                .stream()
                .collect(Collectors.toMap(Role::getRoleCode, r -> r));

        return systemUserRepository.findAllExcludingRoleCode(excludeRoleCode)
                .stream()
                .map(user -> {
                    Role role = rolesMap.get(user.getRole());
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
                            .build();
                })
                .collect(Collectors.toList());
    }
}
*/