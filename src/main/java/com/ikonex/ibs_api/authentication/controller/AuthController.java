package com.ikonex.ibs_api.authentication.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.authentication.dto.ForgotPasswordRequest;
import com.ikonex.ibs_api.authentication.dto.ResetPasswordWithOtpRequest;
import com.ikonex.ibs_api.authentication.service.AuthService;
import com.ikonex.ibs_api.authentication.service.OtpService;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final OtpService otpService;
    private final AuditLogService auditLogService;

    @Operation(summary = "User Login", security = {})
    @PostMapping("/userlogin")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@RequestBody LoginRequest request) {
        try {
            AuthResponse response = authService.login(request);

            auditLogService.log(
                    request.getUsername(),
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.LOGIN,
                    AuditModules.Action.LOGIN,
                    "User '" + request.getUsername() + "' logged in successfully",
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
                    "Failed login attempt for user '" + request.getUsername() + "': " + e.getMessage(),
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
}