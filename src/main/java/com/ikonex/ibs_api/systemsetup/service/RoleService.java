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
import com.ikonex.ibs_api.security.permission.RbacCacheEvictor;
import com.ikonex.ibs_api.systemsetup.RoleKeys;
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
    private final RbacCacheEvictor rbacCacheEvictor;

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

        Role saved = roleRepository.save(role);
        rbacCacheEvictor.evictAfterCommit();
        return saved;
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

        Role saved = roleRepository.save(role);
        rbacCacheEvictor.evictAfterCommit();
        return saved;
    }

    public void delete(Long id) {
        Role role = getById(id);
        roleRepository.delete(role);
        rbacCacheEvictor.evictAfterCommit();
    }
    
    
    public List<UserResponse> getUsersByRoleCode(String roleCode) {

        Optional<Role> role = RoleKeys.codeFor(roleCode)
                .flatMap(roleRepository::findByRoleCode);

        if (role.isEmpty()) {
            return Collections.emptyList();
        }

        // Fail closed on the caller's data scope. This endpoint used to fall back to
        // findByRole (every company) when the caller had no station/company; an
        // out-of-scope caller must see nothing, never the global list. Soft-deleted
        // rows are already excluded by CustomerUser's @SQLRestriction.
        SecurityUtils.DataScope scope = SecurityUtils.currentDataScope();
        List<CustomerUser> users = switch (scope.level()) {
            case ALL -> userRepository.findByRole(role.get().getRoleCode());
            case COMPANY -> userRepository.findByRoleAndCompanyId(
                    role.get().getRoleCode(), scope.companyId());
            case STATION -> userRepository.findByRoleAndStationIdAndCompanyId(
                    role.get().getRoleCode(), scope.stationId(), scope.companyId());
            case NONE -> Collections.emptyList();
        };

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