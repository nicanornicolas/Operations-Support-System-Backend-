package com.ikonex.ibs_api.systemsetup.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.systemsetup.dto.CreateRoleRequest;
import com.ikonex.ibs_api.systemsetup.dto.UpdateRoleRequest;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.service.RoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/setup")
@RequiredArgsConstructor
public class RoleController {

    private final RoleService roleService;

    @PostMapping("/add-role")
    public ResponseEntity<ApiResponse<Role>> create(@RequestBody CreateRoleRequest request) {
        return ResponseFactory.created("Role created successfully",roleService.create(request));
    }

    @GetMapping("all-roles/{id}") 
    public ResponseEntity<ApiResponse<List<Role>>> getAll() {
        return ResponseFactory.success("Roles fetched successfully",roleService.getAll());
    }

    @GetMapping("get-role/{id}")
    public ResponseEntity<ApiResponse<Role>> getById(@PathVariable Long id) {
        return ResponseFactory.success("Role fetched successfully",roleService.getById(id));
    }

    @PutMapping("update-role/{id}")
    public ResponseEntity<ApiResponse<Role>> update(@PathVariable Long id,@RequestBody UpdateRoleRequest request) {
        return ResponseFactory.success("Role updated successfully",roleService.update(id, request)
        );
    }

    /* --dangeroues do now allow delete role. 
    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Object>> delete(@PathVariable Long id) {
        roleService.delete(id);
        return ResponseFactory.success("Role deleted successfully",null);    
    } 
    */
}