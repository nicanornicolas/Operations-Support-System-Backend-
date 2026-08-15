package com.ikonex.ibs_api.authentication.service;

import java.security.SecureRandom;
import java.time.LocalDateTime;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.SysAdminLoginRequest;
import com.ikonex.ibs_api.authentication.dto.SysAdminOtpVerifyRequest;
import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.authentication.entity.OtpToken;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.authentication.repository.OtpTokenRepository;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class SysAdminAuthService
{
private static final int OTP_LENGTH = 6;
private static final int OTP_EXPIRY_MINS = 10;

private final ApiUserRepository apiUserRepository;
private final OtpTokenRepository otpTokenRepository;
private final EmailSenderService emailSenderService;
private final JwtUtil jwtUtil;
private final PasswordEncoder passwordEncoder;

@Transactional
public void login(SysAdminLoginRequest request)
{
    ApiUser user = apiUserRepository
            .findByUsername(request.getUsername())
            .orElseThrow(() ->
                    new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED));

    if(Boolean.TRUE.equals(user.getLocked()))
    {
        throw new RuntimeException(
                "Account locked. Contact administrator.");
    }

    if(!passwordEncoder.matches(
            request.getPassword(),
            user.getLoginpassword()))
    {
        user.setLoginattempts(
                user.getLoginattempts() == null
                        ? 1
                        : user.getLoginattempts() + 1);

        if(user.getLoginattempts() >= 5)
        {
            user.setLocked(true);
        }

        apiUserRepository.save(user);

        throw new ApiException(
                "Invalid username or password", HttpStatus.UNAUTHORIZED);
    }

    user.setLoginattempts(0);
    apiUserRepository.save(user);

    otpTokenRepository.invalidateAllByEmail(
            user.getEmail());

    String otp = generateOtp();

    OtpToken token = OtpToken.builder()
            .email(user.getEmail())
            .otp(otp)
            .expiresAt(
                    LocalDateTime.now()
                            .plusMinutes(OTP_EXPIRY_MINS))
            .used(false)
            .build();

    otpTokenRepository.save(token);

    emailSenderService.send(
            user.getEmail(),
            "System Administrator Login OTP",
            buildOtpEmailBody(otp),
            true);

    log.info(
            "System Admin OTP sent to {}",
            user.getEmail());
}

@Transactional
public AuthResponse verify(
        SysAdminOtpVerifyRequest request)
{
    ApiUser user = apiUserRepository
            .findByUsername(request.getUsername())
            .orElseThrow(() ->
                    new RuntimeException("User not found"));

    OtpToken token =
            otpTokenRepository
                    .findTopByEmailAndUsedFalseOrderByCreatedAtDesc(
                            user.getEmail())
                    .orElseThrow(() ->
                            new RuntimeException(
                                    "No active OTP found"));

    if(token.getExpiresAt()
            .isBefore(LocalDateTime.now()))
    {
        throw new RuntimeException(
                "OTP has expired");
    }

    if(!token.getOtp()
            .equals(request.getOtp()))
    {
        throw new RuntimeException(
                "Invalid OTP");
    }

    token.setUsed(true);
    otpTokenRepository.save(token);

        user.setAccesstime(LocalDateTime.now());
        apiUserRepository.save(user);

        UserPrincipal userPrincipal = UserPrincipal.builder()
            .username(user.getUsername())
            .role("SYSADMIN")
            .stationId(null)
            .companyId(null)
            .companyScope(null)
            .investorScope(null)
            .regionScope(null)
            .build();
        
        String jwtToken = jwtUtil.generateToken(userPrincipal);

        return AuthResponse.builder()
                .token(jwtToken)
                .build();
    }

private String generateOtp()
{
    SecureRandom random = new SecureRandom();

    int bound = (int)Math.pow(10, OTP_LENGTH);

    int value = random.nextInt(bound);

    return String.format(
            "%0" + OTP_LENGTH + "d",
            value);
}

private String buildOtpEmailBody(String otp)
{
    return """
            <html>
              <body style="font-family: Arial, sans-serif;">
                <h2>System Administrator Login</h2>

                <p>
                    Use the OTP below to complete your login.
                </p>

                <div style="
                    font-size:32px;
                    font-weight:bold;
                    letter-spacing:8px;
                    padding:16px;
                    background:#f4f4f4;
                    display:inline-block;
                    border-radius:8px;">
                    %s
                </div>

                <p>
                    This OTP expires in %d minutes.
                </p>
              </body>
            </html>
            """.formatted(
                    otp,
                    OTP_EXPIRY_MINS);
}
}
