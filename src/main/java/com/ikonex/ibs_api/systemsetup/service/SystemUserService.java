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

    // ── Get all users excluding role code 05 ─────────────────────────────────
    public List<SystemUserResponse> getUsersExcludingRole(String excludeRoleCode) {

        // Load all roles into a map for quick lookup by roleCode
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