package com.ikonex.ibs_api.tv.security;

import com.ikonex.ibs_api.security.SecurityUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Who is calling a TV endpoint, after authentication.
 *
 * @param kind        PORTAL (signed portal token) or JWT (staff/customer bearer token)
 * @param companyCode tenant the request acts in; null only for a SYSADMIN status read without a selected company
 * @param station     station code or numeric id (portal: bound in the token; JWT: principal's station)
 * @param routerId    serving router (portal only)
 * @param boundMac    MAC the portal token is bound to (portal only)
 * @param boundPhone  verification phone the portal token is bound to (portal only)
 * @param username    JWT principal (JWT only)
 * @param role        JWT role (JWT only)
 */
public record TvCaller(Kind kind, String companyCode, String station, Long routerId,
                       String boundMac, String boundPhone, String username, String role) {

    public enum Kind { PORTAL, JWT }

    public boolean isPortal() {
        return kind == Kind.PORTAL;
    }

    public boolean isSysadmin() {
        return kind == Kind.JWT && SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(role);
    }

    public boolean isCustomer() {
        return kind == Kind.JWT && ("CUSTOMER".equalsIgnoreCase(role) || SecurityUtils.ROLE_CUSTOMER.equals(role));
    }

    /**
     * Idempotency principal. A portal caller is identified by what the token binds
     * (company, station, MAC, phone), not by the token string, so a retry after
     * re-verification (new token, same device and phone) still dedupes. Hashed so
     * the phone never lands in api_idempotency_cache.
     */
    public String idempotencyScope() {
        if (isPortal()) {
            return "tv-portal:" + sha256(companyCode + "|" + (station == null ? "" : station) + "|" + boundMac + "|" + boundPhone);
        }
        return "jwt:" + username;
    }

    static String sha256(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
