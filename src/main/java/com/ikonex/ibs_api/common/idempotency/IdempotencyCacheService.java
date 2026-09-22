package com.ikonex.ibs_api.common.idempotency;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class IdempotencyCacheService {

    private final JdbcTemplate jdbcTemplate;

    public Optional<CachedResponse> find(String key, String principalName, String endpoint) {
        return jdbcTemplate.query("""
                SELECT response_status, response_body
                FROM api_idempotency_cache
                WHERE idempotency_key = ?
                  AND principal_name = ?
                  AND endpoint = ?
                """, (rs, rowNum) -> new CachedResponse(rs.getInt("response_status"), rs.getString("response_body")),
                key, principalName, endpoint).stream().findFirst();
    }

    public void saveIfAbsent(String key, String principalName, String endpoint, String requestHash,
                             int responseStatus, String responseBody) {
        jdbcTemplate.update("""
                INSERT INTO api_idempotency_cache (
                    idempotency_key, principal_name, endpoint, request_hash, response_status, response_body
                )
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (idempotency_key, principal_name, endpoint) DO NOTHING
                """, key, principalName, endpoint, requestHash, responseStatus, responseBody);
    }

    public String hash(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((raw == null ? "" : raw).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public record CachedResponse(int status, String body) {
    }
}
