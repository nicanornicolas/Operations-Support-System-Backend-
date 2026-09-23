package com.ikonex.ibs_api.authentication.dto;

/** Step-up re-authentication request — the operator re-enters their password. */
public record StepUpVerifyRequest(String password) {
}