package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;

// ── 2. Verify OTP ────────────────────────────────────────────────────────────
// POST /auth/verify-otp  { "email": "...", "otp": "123456" }
@Data
public class VerifyOtpRequest {
    private String email;
    private String otp;
}