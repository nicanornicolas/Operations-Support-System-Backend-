package com.ikonex.ibs_api.authentication.controller;

import org.springframework.http.HttpStatus;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.authentication.dto.ForgotPasswordRequest;
import com.ikonex.ibs_api.authentication.dto.ResetPasswordWithOtpRequest;
import com.ikonex.ibs_api.authentication.dto.SysAdminLoginRequest;
import com.ikonex.ibs_api.authentication.dto.SysAdminOtpVerifyRequest;
import com.ikonex.ibs_api.authentication.service.AuthService;
import com.ikonex.ibs_api.authentication.service.OtpService;
import com.ikonex.ibs_api.authentication.service.SysAdminAuthService;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final OtpService otpService;
    private final AuditLogService auditLogService;
    private final SysAdminAuthService sysAdminAuthService;
    private final PasswordEncoder passwordEncoder;

    @Operation(summary = "User Login", security = {})
    @PostMapping("/userlogin")
    public ResponseEntity<ApiResponse<AuthResponse>> login(
            @RequestHeader(value = "X-Forwarded-For", required = false) String forwardedFor,
            @RequestHeader(value = "User-Agent", required = false) String userAgent,
            @RequestBody LoginRequest request) {
        String ipAddress = forwardedFor != null && !forwardedFor.isBlank()
                ? forwardedFor.split(",")[0].trim()
                : "unknown";
        try {
            AuthResponse response = authService.login(request);

            auditLogService.log(
                    request.getUsername(),
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.LOGIN,
                    AuditModules.Action.LOGIN,
                    "User '" + request.getUsername() + "' logged in successfully from IP " + ipAddress + " using " + userAgent,
                    "/api/v1/auth/userlogin",
                    true
            );

            return ResponseFactory.success("Login successful", response);

        } catch (RuntimeException e) {
            auditLogService.log(
                    request.getUsername(),
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.LOGIN,
                    AuditModules.Action.LOGIN,
                    "Failed login attempt for user '" + request.getUsername() + "' from IP " + ipAddress + " using " + userAgent + ": " + e.getMessage(),
                    "/api/v1/auth/userlogin",
                    true
            );
            return ResponseFactory.error(HttpStatus.UNAUTHORIZED, e.getMessage());
        }
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<ApiResponse<Void>> forgotPassword(@RequestBody ForgotPasswordRequest request) {
        try {
            otpService.sendOtp(request);

            auditLogService.log(
                    request.getEmail(),
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.CHANGE_PASSWORD,
                    AuditModules.Action.POST,
                    "OTP sent to '" + request.getEmail() + "' for password reset",
                    "/api/v1/auth/forgot-password",
                    true
            );

            return ResponseFactory.success("OTP sent to " + request.getEmail() + ". Valid for 10 minutes.", null);

        } catch (RuntimeException e) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping("/reset-password")
    public ResponseEntity<ApiResponse<Void>> resetPassword(@RequestBody ResetPasswordWithOtpRequest request) {
        try {
            otpService.resetPassword(request);

            auditLogService.log(
                    request.getEmail(),
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.CHANGE_PASSWORD,
                    AuditModules.Action.POST,
                    "Password reset successfully for '" + request.getEmail() + "'",
                    "/api/v1/auth/reset-password",
                    true
            );

            return ResponseFactory.success("Password reset successfully.", null);

        } catch (RuntimeException e) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }
    
    @PostMapping("/sysadminlogin")
    public ResponseEntity<?> sysAdminLogin(@RequestBody SysAdminLoginRequest request)
    {
        sysAdminAuthService.login(request);
        return ResponseEntity.ok(Map.of("success", true,"message", "OTP sent successfully"));
    }
    
     
    @PostMapping("/sysadminlogin/verify")
    public ResponseEntity<ApiResponse<AuthResponse>> verifySysAdminLogin(@RequestBody SysAdminOtpVerifyRequest request)
    {
        try
        {
            AuthResponse response = sysAdminAuthService.verify(request);
           auditLogService.log(request.getUsername(),AuditModules.AUTHENTICATION,AuditModules.Sub.LOGIN,AuditModules.Action.LOGIN,
                    "System administrator OTP verified successfully","/api/v1/auth/sysadminlogin/verify",true
            );
            return ResponseFactory.success("Login successful",response);
        }
        catch (RuntimeException ex)
        {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST,ex.getMessage());
        }
    }
    
    @Operation(summary = "view -admin", security = {}) 
    @GetMapping("/active")
    public ResponseEntity<ApiResponse<String>> generatePassword(@RequestParam String password)
    {
        try
        {
            String hash = passwordEncoder.encode(password);
            return ResponseFactory.success("Proceed",hash);
        }
        catch (Exception ex)
        {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST,ex.getMessage());
        }
    } 
}
