package com.ikonex.ibs_api.authentication.controller;


import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.authentication.dto.RegisterRequest;
import com.ikonex.ibs_api.authentication.service.AuthService;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Operation(summary = "Register User",security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/register")
    public ResponseEntity<ApiResponse<AuthResponse>> register(@RequestBody RegisterRequest request)
    {
        return ResponseFactory.created("User created successfully",authService.register(request)
        );
    }
    
    
    //system users login
    @Operation(summary = "User Login",security = {})
    @PostMapping("/userlogin")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@RequestBody LoginRequest request) 
    {
        return ResponseFactory.success("Login successful",authService.login(request)
        );
    }
    
    //customers login:
    @Operation(summary = "Customer Login",security = {})
    @PostMapping("/custlogin")
    public ResponseEntity<ApiResponse<AuthResponse>> custlogin(@RequestBody LoginRequest request) 
    {
        return ResponseFactory.success("Login successful",authService.login(request)
        );
    }   
}