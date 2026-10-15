package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.entity.OtpToken;
import com.ikonex.ibs_api.authentication.repository.OtpTokenRepository;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The emailed sign-in code, switched on in stages by {@code auth.signin-code}:
 * <ul>
 *   <li>{@code OFF}: password only, for everyone (as before).</li>
 *   <li>{@code SYSADMIN}: System Admins enter a code; staff sign in as before.</li>
 *   <li>{@code LOG}: as SYSADMIN, and each staff sign-in also sends a delivery check
 *       (at most once a day per account) and writes to the audit log whether the email
 *       was accepted, so missing or wrong addresses are found before codes are required.</li>
 *   <li>{@code ALL}: System Admins and staff (01, 02, 03) enter a code. Investors and
 *       customers stay on password only.</li>
 * </ul>
 * Setting it back to {@code OFF} and restarting restores password-only sign-in.
 * A code that cannot be sent is always an error the user sees; it is never written to the log.
 */
@Slf4j
@Service
public class SignInCodeService {

    public enum Mode { OFF, SYSADMIN, LOG, ALL }

    public enum Delivery { SENT, NO_EMAIL, SEND_FAILED, ALREADY_CHECKED_TODAY }

    static final int CODE_LENGTH = 6;
    static final int EXPIRY_MINUTES = 10;
    static final int MAX_WRONG_CODES = 5;

    private final Mode mode;
    private final OtpTokenRepository tokens;
    private final EmailSenderService email;
    private final AuditLogService audit;
    private final SecureRandom random = new SecureRandom();
    private final Map<Long, Integer> wrongCodes = new ConcurrentHashMap<>();
    private final Map<String, LocalDate> checkedToday = new ConcurrentHashMap<>();

    public SignInCodeService(@Value("${auth.signin-code:OFF}") String mode,
                             OtpTokenRepository tokens, EmailSenderService email, AuditLogService audit) {
        this.mode = parse(mode);
        this.tokens = tokens;
        this.email = email;
        this.audit = audit;
        log.info("[Auth] auth.signin-code={}", this.mode);
    }

    static Mode parse(String value) {
        try {
            return Mode.valueOf(value == null ? "OFF" : value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("auth.signin-code must be OFF, SYSADMIN, LOG or ALL, not '" + value + "'");
        }
    }

    public Mode mode() {
        return mode;
    }

    public boolean requiredForSysAdmin() {
        return mode != Mode.OFF;
    }

    public boolean requiredForStaff() {
        return mode == Mode.ALL;
    }

    public boolean deliveryCheckForStaff() {
        return mode == Mode.LOG;
    }

    /** Creates a code and emails it; throws when the account has no email or the email cannot be sent. */
    public void issue(String address) {
        if (address == null || address.isBlank()) {
            throw new ApiException("This account has no email address for a sign-in code. Ask an administrator to add one.",
                    HttpStatus.CONFLICT);
        }
        String to = address.trim().toLowerCase(Locale.ROOT);
        tokens.invalidateAllByEmailAndPurpose(to, OtpToken.SIGN_IN);
        String code = newCode();
        OtpToken token = tokens.save(OtpToken.builder().email(to).otp(hash(code)).purpose(OtpToken.SIGN_IN)
                .expiresAt(LocalDateTime.now().plusMinutes(EXPIRY_MINUTES)).used(false).createdAt(LocalDateTime.now()).build());
        try {
            email.sendStrict(to, "Your sign-in code", codeEmail(code), true);
        } catch (RuntimeException e) {
            token.setUsed(true);
            tokens.save(token);
            log.warn("[Auth] SIGNIN_CODE_NOT_SENT to={} reason={}", to, e.getMessage());
            throw new ApiException("The sign-in code could not be sent. Try again shortly, or contact an administrator.",
                    HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    /** Accepts the latest unused code for this address once; five wrong codes end it. */
    public void verify(String address, String code) {
        String to = address == null ? "" : address.trim().toLowerCase(Locale.ROOT);
        OtpToken token = tokens.findTopByEmailAndPurposeAndUsedFalseOrderByCreatedAtDesc(to, OtpToken.SIGN_IN)
                .orElseThrow(() -> new ApiException("No sign-in code is waiting. Sign in again.", HttpStatus.UNAUTHORIZED));
        if (token.getExpiresAt().isBefore(LocalDateTime.now())) {
            end(token);
            throw new ApiException("The sign-in code has expired. Sign in again.", HttpStatus.UNAUTHORIZED);
        }
        if (code == null || !MessageDigest.isEqual(hash(code.trim()).getBytes(StandardCharsets.UTF_8),
                token.getOtp().getBytes(StandardCharsets.UTF_8))) {
            int wrong = wrongCodes.merge(token.getId(), 1, Integer::sum);
            if (wrong >= MAX_WRONG_CODES) {
                end(token);
                throw new ApiException("Too many wrong codes. Sign in again.", HttpStatus.UNAUTHORIZED);
            }
            throw new ApiException("The sign-in code is not correct.", HttpStatus.UNAUTHORIZED);
        }
        end(token);
    }

    /**
     * LOG mode: tells a staff member that sign-in codes are coming and records whether the
     * email was accepted. Never stops the sign-in.
     */
    public Delivery checkDelivery(String username, String address) {
        String key = username == null ? "" : username.toLowerCase(Locale.ROOT);
        LocalDate today = LocalDate.now();
        if (today.equals(checkedToday.get(key))) {
            return Delivery.ALREADY_CHECKED_TODAY;
        }
        checkedToday.put(key, today);
        Delivery result;
        String reason = "";
        if (address == null || address.isBlank()) {
            result = Delivery.NO_EMAIL;
        } else {
            try {
                email.sendStrict(address.trim(), "Sign-in codes are coming", noticeEmail(), true);
                result = Delivery.SENT;
            } catch (RuntimeException e) {
                result = Delivery.SEND_FAILED;
                reason = " (" + e.getMessage() + ")";
            }
        }
        log.info("[Auth] SIGNIN_CODE_CHECK user={} result={}", username, result);
        try {
            audit.log(username, AuditModules.AUTHENTICATION, AuditModules.Sub.SIGNIN_CODE_CHECK, AuditModules.Action.LOGIN,
                    "Sign-in code delivery check for '" + username + "': " + result + reason, "/api/v1/auth/userlogin", true);
        } catch (RuntimeException e) {
            log.warn("[Auth] sign-in code check not audited for {}: {}", username, e.getMessage());
        }
        return result;
    }

    private void end(OtpToken token) {
        token.setUsed(true);
        tokens.save(token);
        wrongCodes.remove(token.getId());
    }

    private String newCode() {
        return String.format("%0" + CODE_LENGTH + "d", random.nextInt((int) Math.pow(10, CODE_LENGTH)));
    }

    static String hash(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String codeEmail(String code) {
        return """
                <p>Your sign-in code is:</p>
                <p style="font-size:24px;font-weight:bold;letter-spacing:4px">%s</p>
                <p>It expires in %d minutes. If you did not just sign in, change your password and tell your administrator.</p>
                """.formatted(code, EXPIRY_MINUTES);
    }

    private static String noticeEmail() {
        return """
                <p>Soon, signing in will also ask for a code sent to this email address.</p>
                <p>You do not need to do anything now. If this address is wrong, ask your administrator to correct it.</p>
                """;
    }
}
