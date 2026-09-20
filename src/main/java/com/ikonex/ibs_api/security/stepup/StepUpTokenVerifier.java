package com.ikonex.ibs_api.security.stepup;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Date;

/**
 * Validates a step-up token presented in {@code X-Step-Up-Token}. The token
 * must be signature-valid, carry {@code typ=step-up}, belong to the CURRENT
 * authenticated principal, and not be expired. Any failure yields HTTP 428 so
 * the client can open the step-up modal and replay the original request.
 */
@Component
@RequiredArgsConstructor
public class StepUpTokenVerifier {

    private static final HttpStatus PRECONDITION_REQUIRED = HttpStatus.PRECONDITION_REQUIRED;

    private final JwtUtil jwtUtil;

    public void verify(String token, String expectedUsername) {
        if (token == null || token.isBlank()) {
            throw new ApiException("Step-up verification required", PRECONDITION_REQUIRED);
        }
        try {
            String type = jwtUtil.extractClaim(token, JwtUtil.STEP_UP_CLAIM_TYPE);
            String subject = jwtUtil.extractUsername(token);
            Date expiresAt = jwtUtil.extractExpiration(token);

            if (!JwtUtil.STEP_UP_TYPE_VALUE.equalsIgnoreCase(type)) {
                throw new ApiException("Step-up verification required", PRECONDITION_REQUIRED);
            }
            if (expectedUsername == null || subject == null
                    || !expectedUsername.equalsIgnoreCase(subject)) {
                throw new ApiException("Step-up verification required", PRECONDITION_REQUIRED);
            }
            if (expiresAt == null || expiresAt.before(new Date())) {
                throw new ApiException("Step-up verification required", PRECONDITION_REQUIRED);
            }
        } catch (ApiException alreadyHandled) {
            throw alreadyHandled;
        } catch (JwtException | IllegalArgumentException e) {
            throw new ApiException("Step-up verification required", PRECONDITION_REQUIRED);
        }
    }
}