package com.ikonex.ibs_api.authentication.controller;


import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ikonex.ibs_api.authentication.dto.AdminResetPasswordRequest;
import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.authentication.dto.RegisterRequest;
import com.ikonex.ibs_api.authentication.dto.ResetPasswordRequest;
import com.ikonex.ibs_api.authentication.service.AuthService;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
  
    //system users login
    @Operation(summary = "User Login",security = {})
    @PostMapping("/userlogin")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@RequestBody LoginRequest request) 
    {
        return ResponseFactory.success("Login successful",authService.login(request)
        );
    }
    
     
    @Operation(summary = "User Reset own password")
    @PostMapping("/reset-password")
    public ResponseEntity<ApiResponse<Void>> resetPassword(
            @Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request);
        return ResponseFactory.success("Password reset successfully", null);
    }

 
    @Operation(summary = "Admin reset staff password")
    @PostMapping("/admin/reset-password/{idxno}")
    public ResponseEntity<ApiResponse<Void>> adminResetPassword(
            @PathVariable Long idxno,
            @Valid @RequestBody AdminResetPasswordRequest request) {
        authService.adminResetPassword(idxno, request);
        return ResponseFactory.success("Password reset successfully", null);
    }

 
    /*
		    @Operation(summary = "Customer reset own password")
		    @PostMapping("/customer/reset-password")
		    public ResponseEntity<ApiResponse<Void>> resetCustomerPassword(
		            @Valid @RequestBody ResetPasswordRequest request) {
		        authService.resetCustomerPassword(request);
		        return ResponseFactory.success("Password reset successfully", null);
		    }
		    
		    
		    @Operation(summary = "Admin reset customer password")
		    @PostMapping("/admin/reset-customer-password/{idxno}")
		    public ResponseEntity<ApiResponse<Void>> adminResetCustomerPassword(
		            @PathVariable Long idxno,
		            @Valid @RequestBody AdminResetPasswordRequest request) {
		        authService.adminResetCustomerPassword(idxno, request);
		        return ResponseFactory.success("Password reset successfully", null);
		    }
		    
		      
		    @Operation(summary = "Add User",security = @SecurityRequirement(name = "bearerAuth"))
		    @PostMapping("user/register")
		    public ResponseEntity<ApiResponse<AuthResponse>> register(@Valid @RequestBody RegisterRequest request) {
		        return ResponseFactory.created("User created successfully", authService.register(request));
		    }
		    
		    
		        
		    @Operation(summary = "Customer Login", security = {})
		    @PostMapping("/custlogin")
		    public ResponseEntity<ApiResponse<AuthResponse>> custLogin(@RequestBody LoginRequest request) {
		        return ResponseFactory.success("Login successful", authService.custLogin(request));
		    }  
    
    */
}