package com.ikonex.ibs_api.systemsetup.service;

import java.util.List;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.util.Collections;
import java.util.Optional;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.dto.CreateRoleRequest;
import com.ikonex.ibs_api.systemsetup.dto.UpdateRoleRequest;
import com.ikonex.ibs_api.systemsetup.dto.UserResponse;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import com.ikonex.ibs_api.systemsetup.repository.SystemUserRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class RoleService {

  
    @Autowired
    private SystemUserRepository userRepository;
    
    private final RoleRepository roleRepository;

    public Role create(CreateRoleRequest request) {

        if (roleRepository.existsByRoleCode(request.getRoleCode())) {
            throw new ApiException("Role code already exists", HttpStatus.CONFLICT);
        }

        if (roleRepository.existsByName(request.getName())) {
            throw new ApiException("Role name already exists", HttpStatus.CONFLICT);
        }

        Role role = Role.builder()
                .roleCode(request.getRoleCode())
                .name(request.getName())
                .description(request.getDescription())
                .build();

        return roleRepository.save(role);
    }

    public List<Role> getAll() {
        return roleRepository.findAll();
    }

    public Role getById(Long id) {
        return roleRepository.findById(id)
                .orElseThrow(() ->
                        new ApiException("Role not found", HttpStatus.NOT_FOUND));
    }

    public Role update(Long id, UpdateRoleRequest request) {

        Role role = getById(id);

        if (!role.getRoleCode().equals(request.getRoleCode())
                && roleRepository.existsByRoleCode(request.getRoleCode())) {

            throw new ApiException("Role code already exists", HttpStatus.CONFLICT);
        }

        if (!role.getName().equals(request.getName())
                && roleRepository.existsByName(request.getName())) {

            throw new ApiException("Role name already exists", HttpStatus.CONFLICT);
        }

        role.setRoleCode(request.getRoleCode());
        role.setName(request.getName());
        role.setDescription(request.getDescription());

        return roleRepository.save(role);
    }

    public void delete(Long id) {
        Role role = getById(id);
        roleRepository.delete(role);
    }
    
    
    public List<UserResponse> getUsersByRoleCode(String roleCode) {

        Optional<Role> role = roleRepository.findByRoleCode(roleCode);

        if (role.isEmpty()) {
            return Collections.emptyList();
        }

        List<CustomerUser> users;
        UserPrincipal caller = SecurityUtils.getCurrentUser();
        if (caller == null) {
            return Collections.emptyList();
        }
        if (SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(caller.getRole())) {
            users = userRepository.findByRole(role.get().getRoleCode());
        } else if (caller.getStationId() != null && caller.getCompanyId() != null) {
            // R-17: scope role-user reads to the caller's station+company —
            // previously this returned every user with the role across all companies.
            users = userRepository.findByRoleAndStationIdAndCompanyId(
                    role.get().getRoleCode(), caller.getStationId(), caller.getCompanyId());
        } else {
            users = userRepository.findByRole(role.get().getRoleCode());
        }

        return users.stream()
                .map(user -> {
                    UserResponse dto = new UserResponse();
                    dto.setIdxno(user.getIdxno());
                    dto.setUsername(user.getUsername());
                    dto.setUserId(user.getUserId());
                    dto.setRole(user.getRole());
                    dto.setCreatedAt(user.getCreatedAt());
                    dto.setIsActive(user.getIsactive());
                    dto.setFname(user.getFname());
                    dto.setMiddleName(user.getMiddleName());
                    dto.setOtherName(user.getOtherName());
                    dto.setFullName(user.getFullName());
                    dto.setEmail(user.getEmail());
                    dto.setPhoneNumber(user.getPhoneNumber());
                    dto.setCanLogin(user.getCanLogin());
                    return dto;
                })
                .collect(Collectors.toList());
    }
}