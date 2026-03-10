package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.dto.ForgotPasswordRequest;
import com.ikonex.ibs_api.authentication.dto.ResetPasswordWithOtpRequest;
import com.ikonex.ibs_api.authentication.dto.VerifyOtpRequest;
import com.ikonex.ibs_api.authentication.entity.OtpToken;
import com.ikonex.ibs_api.authentication.entity.User;
import com.ikonex.ibs_api.authentication.repository.OtpTokenRepository;
import com.ikonex.ibs_api.authentication.repository.UserRepository;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class OtpService {

    private static final int OTP_LENGTH       = 6;
    private static final int OTP_EXPIRY_MINS  = 10;

    private final OtpTokenRepository   otpTokenRepository;
    private final UserRepository       userRepository;
    private final EmailSenderService   emailSenderService;
    private final PasswordEncoder      passwordEncoder;

    // ── STEP 1: Generate OTP and email it ────────────────────────────────────
    @Transactional
    public void sendOtp(ForgotPasswordRequest request) {
        String email = request.getEmail().trim().toLowerCase();

        // Verify user exists
        userRepository.findByEmail(email)
                .orElseThrow(() -> new RuntimeException("No account found for email: " + email));

        // Invalidate any previous unused OTPs for this email
        otpTokenRepository.invalidateAllByEmail(email);

        // Generate a new OTP
        String otp = generateOtp();

        // Persist
        OtpToken token = OtpToken.builder()
                .email(email)
                .otp(otp)
                .expiresAt(LocalDateTime.now().plusMinutes(OTP_EXPIRY_MINS))
                .used(false)
                .build();
        otpTokenRepository.save(token);

        // Send email using the active EMAIL provider from notification_providers
        String subject = "Your Password Reset OTP";
        String body    = buildOtpEmailBody(otp);
        emailSenderService.send(email, subject, body, true);

        log.info("OTP sent to {}", email);
    }

    // ── STEP 2: Verify OTP (optional standalone endpoint) ────────────────────
    public void verifyOtp(VerifyOtpRequest request) {
        validateOtp(request.getEmail().trim().toLowerCase(), request.getOtp());
    }

    // ── STEP 3: Reset password after OTP verified ────────────────────────────
    @Transactional
    public void resetPassword(ResetPasswordWithOtpRequest request) {
        String email = request.getEmail().trim().toLowerCase();

        // Validate OTP
        OtpToken token = validateOtp(email, request.getOtp());

        // Mark OTP as used
        token.setUsed(true);
        otpTokenRepository.save(token);

        // Update password
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new RuntimeException("User not found"));

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);

        log.info("Password reset successfully for {}", email);
    }

    // ── Internal: validate OTP and return the token ───────────────────────────
    private OtpToken validateOtp(String email, String otp) {
        OtpToken token = otpTokenRepository
                .findTopByEmailAndUsedFalseOrderByCreatedAtDesc(email)
                .orElseThrow(() -> new RuntimeException("No active OTP found. Please request a new one."));

        if (token.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new RuntimeException("OTP has expired. Please request a new one.");
        }

        if (!token.getOtp().equals(otp)) {
            throw new RuntimeException("Invalid OTP.");
        }

        return token;
    }

    // ── Internal: generate a numeric OTP ─────────────────────────────────────
    private String generateOtp() {
        SecureRandom random = new SecureRandom();
        int bound = (int) Math.pow(10, OTP_LENGTH);
        int value = random.nextInt(bound);
        return String.format("%0" + OTP_LENGTH + "d", value);
    }

    // ── Internal: build HTML email body ──────────────────────────────────────
    private String buildOtpEmailBody(String otp) {
        return """
                <html>
                  <body style="font-family: Arial, sans-serif; color: #333;">
                    <h2>Password Reset Request</h2>
                    <p>Use the OTP below to reset your password. It expires in %d minutes.</p>
                    <div style="font-size:32px; font-weight:bold; letter-spacing:8px;
                                padding:16px; background:#f4f4f4; display:inline-block;
                                border-radius:8px; margin:12px 0;">
                      %s
                    </div>
                    <p>If you did not request this, please ignore this email.</p>
                    <hr/>
                    <small>This OTP is valid for %d minutes only.</small>
                  </body>
                </html>
                """.formatted(OTP_EXPIRY_MINS, otp, OTP_EXPIRY_MINS);
    }
}