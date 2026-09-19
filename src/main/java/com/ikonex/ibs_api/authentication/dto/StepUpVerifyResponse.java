package com.ikonex.ibs_api.authentication.dto;

import java.util.Date;

/** Step-up verification result: a 10-minute {@code typ=step-up} token. */
public record StepUpVerifyResponse(
        String token,
        long expiresInSeconds,
        Date expiresAt) {
}