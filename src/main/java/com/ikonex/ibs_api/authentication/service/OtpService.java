package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.dto.ForgotPasswordRequest;
import com.ikonex.ibs_api.authentication.dto.ResetPasswordWithOtpRequest;
import com.ikonex.ibs_api.authentication.dto.VerifyOtpRequest;
import com.ikonex.ibs_api.authentication.entity.OtpToken;
import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.authentication.repository.OtpTokenRepository;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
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
    private final CustomerUserRepository userRepository;
    private final EmailSenderService   emailSenderService;
    private final PasswordEncoder      passwordEncoder;
    /** Platform administrators recover their password the same way, from their own email. */
    private final ApiUserRepository    apiUserRepository;

   
    /**
     * Sends a password-reset code when an account uses this email.
     *
     * @return false when no account uses it; the caller answers the same either way, so the
     *         answer never tells an outsider which emails are registered
     */
    @Transactional
    public boolean sendOtp(ForgotPasswordRequest request) {
        if (request.getEmail() == null || request.getEmail().isBlank()) {
            throw new IllegalArgumentException("Enter your email address");
        }
        String email = request.getEmail().trim().toLowerCase();

        if (userRepository.findByEmail(email).isEmpty() && apiUserRepository.findFirstByEmailIgnoreCase(email).isEmpty()) {
            log.info("Password reset asked for an email no account uses");
            return false;
        }
       
        otpTokenRepository.invalidateAllByEmailAndPurpose(email, OtpToken.PASSWORD_RESET);

        String otp = generateOtp();
    
        OtpToken token = OtpToken.builder()
                .email(email)
                .otp(otp)
                .expiresAt(LocalDateTime.now().plusMinutes(OTP_EXPIRY_MINS))
                .used(false)
                .build();
        otpTokenRepository.save(token);
  
        String subject = "Your Password Reset OTP";
        String body    = buildOtpEmailBody(otp);
        emailSenderService.send(email, subject, body, true);

        log.info("OTP sent to {}", email);
        return true;
    }

    public void verifyOtp(VerifyOtpRequest request) {
        validateOtp(request.getEmail().trim().toLowerCase(), request.getOtp());
    }

    @Transactional
    public void resetPassword(ResetPasswordWithOtpRequest request) {
        String email = request.getEmail().trim().toLowerCase();       
        OtpToken token = validateOtp(email, request.getOtp());
        token.setUsed(true);
        otpTokenRepository.save(token);
     
        java.util.Optional<CustomerUser> companyAccount = userRepository.findByEmail(email);
        if (companyAccount.isPresent()) {
            CustomerUser user = companyAccount.get();
            user.setPassword(passwordEncoder.encode(request.getNewPassword()));
            // the emailed code proves ownership, so a lock from wrong passwords ends with it
            user.setAccountLocked(false);
            user.setFailedLoginAttempts(0);
            userRepository.save(user);
        } else {
            ApiUser admin = apiUserRepository.findFirstByEmailIgnoreCase(email)
                    .orElseThrow(() -> new RuntimeException("User not found"));
            // an administrator's password keeps the stricter rule
            SysAdminAuthService.requirePasswordPolicy(request.getNewPassword());
            admin.setLoginpassword(passwordEncoder.encode(request.getNewPassword()));
            admin.setLocked(false);
            admin.setLoginattempts(0);
            apiUserRepository.save(admin);
        }

        log.info("Password reset successfully for {}", email);
    }

    private OtpToken validateOtp(String email, String otp) {
        OtpToken token = otpTokenRepository
                .findTopByEmailAndPurposeAndUsedFalseOrderByCreatedAtDesc(email, OtpToken.PASSWORD_RESET)
                .orElseThrow(() -> new RuntimeException("No active OTP found. Please request a new one."));

        if (token.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new RuntimeException("OTP has expired. Please request a new one.");
        }

        if (!token.getOtp().equals(otp)) {
            throw new RuntimeException("Invalid OTP.");
        }

        return token;
    }

    private String generateOtp() {
        SecureRandom random = new SecureRandom();
        int bound = (int) Math.pow(10, OTP_LENGTH);
        int value = random.nextInt(bound);
        return String.format("%0" + OTP_LENGTH + "d", value);
    }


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
