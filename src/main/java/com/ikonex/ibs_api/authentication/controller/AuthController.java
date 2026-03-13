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
import com.ikonex.ibs_api.authentication.dto.VerifyOtpRequest;
import com.ikonex.ibs_api.authentication.service.AuthService;
import com.ikonex.ibs_api.authentication.service.OtpService;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final OtpService otpService;

    // ── Login ────────────────────────────────────────────────────────────────
    @Operation(summary = "User Login", security = {})
    @PostMapping("/userlogin")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@RequestBody LoginRequest request) {
        return ResponseFactory.success("Login successful", authService.login(request));
    }

    // ── STEP 1: Request OTP ──────────────────────────────────────────────────
    @PostMapping("/forgot-password")
    public ResponseEntity<ApiResponse<Void>> forgotPassword(@RequestBody ForgotPasswordRequest request) {
        try {
            otpService.sendOtp(request);
            return ResponseFactory.success("OTP sent to " + request.getEmail() + ". Valid for 10 minutes.", null);
        } catch (RuntimeException e) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /*── STEP 2: Verify OTP ───────────────────────────────────────────────────
    @PostMapping("/verify-otp")
    public ResponseEntity<ApiResponse<Void>> verifyOtp(@RequestBody VerifyOtpRequest request) {
        try {
            otpService.verifyOtp(request);
            return ResponseFactory.success("OTP verified successfully.", null);
        } catch (RuntimeException e) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }
    */

    // ── STEP 3: Reset Password ───────────────────────────────────────────────
    @PostMapping("/reset-password")
    public ResponseEntity<ApiResponse<Void>> resetPassword(@RequestBody ResetPasswordWithOtpRequest request) {
        try {
            otpService.resetPassword(request);
            return ResponseFactory.success("Password reset successfully.", null);
        } catch (RuntimeException e) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }
}