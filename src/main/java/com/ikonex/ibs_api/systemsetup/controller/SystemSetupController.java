package com.ikonex.ibs_api.systemsetup.controller;


import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.RegisterRequest;
import com.ikonex.ibs_api.authentication.service.AuthService;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.dto.CreateRoleRequest;
import com.ikonex.ibs_api.systemsetup.dto.MenuResponse;
import com.ikonex.ibs_api.systemsetup.dto.RoleMenuPermissionRequest;
import com.ikonex.ibs_api.systemsetup.dto.RoleMenuResponse;
import com.ikonex.ibs_api.systemsetup.dto.UpdateRoleRequest;
import com.ikonex.ibs_api.systemsetup.dto.UserResponse;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.service.MenuItemService;
import com.ikonex.ibs_api.systemsetup.service.RoleMenuService;
import com.ikonex.ibs_api.systemsetup.service.RoleService;
import com.ikonex.ibs_api.systemsetup.service.SystemParameterService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/system-setup")
@RequiredArgsConstructor

public class SystemSetupController {
	  private final MenuItemService service;
	  private final RoleService roleService;
	  private final RoleMenuService rservice; 
	  private final AuthService authService;
	  private final SystemParameterService systemParameterService;

// Add System Users
	   @Operation(summary = "Add System User",security = @SecurityRequirement(name = "bearerAuth"))
	    @PostMapping("user/register")
	    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
	    @RequiresPermission(menu = "SYSTEM_USERS", action = Action.CREATE)
	    public ResponseEntity<ApiResponse<AuthResponse>> register(@Valid @RequestBody RegisterRequest request) {
	        return ResponseFactory.created("User created successfully", authService.register(request));
	    }
	    
// 1. Menu Items 
	    @Operation(summary = "All Menus",security = @SecurityRequirement(name = "bearerAuth"))
	    @GetMapping("/all-menus")
	    @RequiresPermission(menu = "SYSTEM_ACCESS")
	    public ResponseEntity<ApiResponse<List<MenuResponse>>> getMenuTree()
            {
	        List<MenuResponse> menuTree = service.getFullMenuTree();
	        ApiResponse<List<MenuResponse>> response = ApiResponse.<List<MenuResponse>>builder()
	                        .status(HttpStatus.OK.value()).success(true)
	                        .message("Menu loaded successfully").data(menuTree)
	                        .timestamp(LocalDateTime.now()).build();
	        return ResponseEntity.ok(response);
	    }
	

//  2. Roles 
	    
	    @Operation(summary = "Create Role",security = @SecurityRequirement(name = "bearerAuth"))
	    @com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Roles and menu permissions are one catalogue shared by every company")
	    @PostMapping("/add-role")
	    @PreAuthorize("hasRole('SYSADMIN')")
	    @RequiresPermission(menu = "SYSTEM_ACCESS", action = Action.CREATE)
	    public ResponseEntity<ApiResponse<Role>> create(@RequestBody CreateRoleRequest request) {
	        return ResponseFactory.created("Role created successfully",roleService.create(request));
	    }

	    @Operation(summary = "All Roles",security = @SecurityRequirement(name = "bearerAuth"))
	    @GetMapping("all-roles") 
	    @RequiresPermission(menu = "SYSTEM_ACCESS")
	    public ResponseEntity<ApiResponse<List<Role>>> getAll() {
	        return ResponseFactory.success("Roles fetched successfully",roleService.getAll());
	    }

	    @Operation(summary = "Role By Id",security = @SecurityRequirement(name = "bearerAuth"))
	    @GetMapping("get-role/{id}")
	    @RequiresPermission(menu = "SYSTEM_ACCESS")
	    public ResponseEntity<ApiResponse<Role>> getById(@PathVariable Long id) {
	        return ResponseFactory.success("Role fetched successfully",roleService.getById(id));
	    }

	    @Operation(summary = "Update Role",security = @SecurityRequirement(name = "bearerAuth"))
	    @com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Roles and menu permissions are one catalogue shared by every company")
	    @PutMapping("update-role/{id}")
	    @PreAuthorize("hasRole('SYSADMIN')")
	    @RequiresPermission(menu = "SYSTEM_ACCESS", action = Action.EDIT)
	    public ResponseEntity<ApiResponse<Role>> update(@PathVariable Long id,@RequestBody UpdateRoleRequest request) {
	        return ResponseFactory.success("Role updated successfully",roleService.update(id, request)
	        );
	    }

	    /* -- do now allow delete role. 
	    @DeleteMapping("/{id}")
	    public ResponseEntity<ApiResponse<Object>> delete(@PathVariable Long id) {
	        roleService.delete(id);
	        return ResponseFactory.success("Role deleted successfully",null);    
	    } 
	    */
	    

	    
 //  3. Roles Menu Mapping
	    
	    @Operation(summary = "Get Menus By RoleCode",security = @SecurityRequirement(name = "bearerAuth"))
	    @GetMapping("/{roleCode}/menus")
	    @PublicEndpoint("GET /{roleCode}/menus — login-time navigation fetch")
	    public ResponseEntity<ApiResponse<List<RoleMenuResponse>>> getRoleMenus(@PathVariable String roleCode) 
	    {
	        return ResponseEntity.ok(
	                ApiResponse.<List<RoleMenuResponse>>builder()
	                        .status(200).success(true)
	                        .message("Role menus loaded").data(rservice.getMenusByRoleCode(roleCode))
	                        .timestamp(LocalDateTime.now()).build()
	        );
	    }
	    

	    @Operation(summary = "Assign Menu To RoleCode",security = @SecurityRequirement(name = "bearerAuth"))
	    @com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Roles and menu permissions are one catalogue shared by every company")
	    @PostMapping("/{roleCode}/menus")
	    @PreAuthorize("hasRole('SYSADMIN')")
	    @RequiresPermission(menu = "SYSTEM_ACCESS", action = Action.EDIT)
	    public ResponseEntity<ApiResponse<String>> assignPermission(@PathVariable String roleCode,@RequestBody RoleMenuPermissionRequest request)
	    {
	        rservice.savePermission(roleCode, request);

	        return ResponseEntity.ok(
	                ApiResponse.<String>builder()
	                        .status(200).success(true)
	                        .message("Permission saved successfully")
	                        .data("OK").timestamp(LocalDateTime.now()).build()
	        );
	    }   
	    
	    
	    
    @Operation(summary = "Get Users By Role Code", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/{roleCode}/users")
    @RequiresPermission(menu = "SYSTEM_USERS")
    public ResponseEntity<ApiResponse<List<UserResponse>>> getUsersByRole(@PathVariable String roleCode) 
    {
        // 200 with an empty list, never 404: "no members" and "out of scope" must be
        // indistinguishable to the caller's scope guards.
        List<UserResponse> users = roleService.getUsersByRoleCode(roleCode);

        return ResponseEntity.ok(
                ApiResponse.<List<UserResponse>>builder()
                        .status(200).success(true)
                        .message("Users fetched successfully").data(users)
                        .timestamp(LocalDateTime.now()).build()
        );
    }
	    
	    
	    @Operation(summary = "Get System Parameters",security = @SecurityRequirement(name = "bearerAuth"))
	    @GetMapping("/parameters")
	    @RequiresPermission(menu = "SYSTEM_ACCESS")
	    public ResponseEntity<ApiResponse<Map<String, List<String>>>> getParameters() 
	    {
	        Map<String, List<String>> parameters = systemParameterService.getParameters();
	        return ResponseEntity.ok(
	                ApiResponse.<Map<String, List<String>>>builder()
	                        .status(200).success(true).message("Parameters fetched successfully")
	                        .data(parameters).timestamp(LocalDateTime.now()).build()
	        );
	    }
}
