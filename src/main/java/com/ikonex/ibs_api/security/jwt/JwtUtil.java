package com.ikonex.ibs_api.security.jwt;

import java.security.Key;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class JwtUtil {

    public static final String STEP_UP_CLAIM_TYPE = "typ";
    public static final String STEP_UP_TYPE_VALUE = "step-up";
    public static final long STEP_UP_TTL_MS = 600_000L;

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration-ms}")
    private long expirationMs;

    /**
     * Post-deploy assertion hook: the effective access-token TTL must match the
     * configured {@code JWT_EXPIRATION_MS} (8h = 28800000), not a silent fallback.
     */
    @PostConstruct
    void logEffectiveTtl() {
        log.info("JWT access-token TTL configured: {} ms", expirationMs);
    }

    private Key getSigningKey() {
        return Keys.hmacShaKeyFor(secret.getBytes());
    }

    /**
     * Short-lived re-authentication token. Same signing key as the session JWT;
     * distinct 10-minute lifetime and a {@code typ=step-up} claim. jjwt validates
     * the signature only — callers must compare the type, subject and expiration
     * themselves (see StepUpTokenVerifier).
     */
    public String generateStepUpToken(String username) {
        return Jwts.builder()
                .setSubject(username)
                .claim(STEP_UP_CLAIM_TYPE, STEP_UP_TYPE_VALUE)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + STEP_UP_TTL_MS))
                .signWith(getSigningKey(), SignatureAlgorithm.HS256)
                .compact();
    }

    public String extractClaim(String token, String name) {
        Object value = getClaims(token).get(name);
        return value == null ? null : String.valueOf(value);
    }

    public String generateToken(String username, String roleCode) {
        return generateToken(username, roleCode, null, null);
    }

    public String generateToken(String username, String roleCode, String stationId, String companyId) {
        return Jwts.builder()
                .setSubject(username)
                .claim("role", roleCode)       
                .claim("stationId", stationId)       
                .claim("companyId", companyId)       
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + expirationMs))
                .signWith(getSigningKey(), SignatureAlgorithm.HS256)
                .compact();
    }

    public String generateToken(UserPrincipal userPrincipal) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userPrincipal.getUsername());
        claims.put("role", userPrincipal.getRole());
        claims.put("stationId", userPrincipal.getStationId());
        claims.put("companyId", userPrincipal.getCompanyScope());
        claims.put("companyScope", userPrincipal.getCompanyScope());
        claims.put("investorScope", userPrincipal.getInvestorScope());
        claims.put("regionScope", userPrincipal.getRegionScope());
        
        return Jwts.builder()
                .setClaims(claims)
                .setSubject(userPrincipal.getUsername())
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + expirationMs))
                .signWith(getSigningKey(), SignatureAlgorithm.HS256)
                .compact();
    }

    public String extractUsername(String token) {
        return getClaims(token).getSubject();
    }

    public String extractRole(String token) {
        return getClaims(token).get("role", String.class);
    }

    public String extractStationId(String token) {
        return getClaims(token).get("stationId", String.class);
    }

    public String extractCompanyId(String token) {
        return getClaims(token).get("companyId", String.class);
    }

    public UUID extractInvestorScope(String token) {
        Object value = getClaims(token).get("investorScope");
        if (value == null) return null;
        if (value instanceof String) {
            return UUID.fromString((String) value);
        }
        return null;
    }

    public Long extractRegionScope(String token) {
        Object value = getClaims(token).get("regionScope");
        if (value == null) return null;
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value instanceof String) {
            return Long.parseLong((String) value);
        }
        return null;
    }

    public Date extractExpiration(String token) {
        return getClaims(token).getExpiration();
    }

    public boolean isTokenValid(String token) {
        try {
            getClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    private Claims getClaims(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(getSigningKey())
                .build()
                .parseClaimsJws(token)
                .getBody();
    }
}