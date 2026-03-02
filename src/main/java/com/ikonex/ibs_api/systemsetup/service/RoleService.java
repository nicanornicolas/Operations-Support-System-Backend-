package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.systemsetup.dto.CreateRoleRequest;
import com.ikonex.ibs_api.systemsetup.dto.UpdateRoleRequest;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class RoleService {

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
}