package com.ikonex.ibs_api.security.jwt.service;

import org.springframework.stereotype.Service;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;

@Service
public class JwtBlacklistService {

    private final Set<String> blacklistedTokens = new HashSet<>();

    /**
     * Add a token to the blacklist
     * @param token the JWT token to blacklist
     * @param username the username associated with the token
     * @param expiration the token expiration date
     */
    public void blacklistToken(String token, String username, Date expiration) {
        blacklistedTokens.add(token);
        // Optional: You could store additional metadata or use a database
        // to persist blacklisted tokens and clean them up after expiration
    }

    /**
     * Check if a token is blacklisted
     * @param token the JWT token to check
     * @return true if the token is blacklisted, false otherwise
     */
    public boolean isBlacklisted(String token) {
        return blacklistedTokens.contains(token);
    }

    /**
     * Clear all blacklisted tokens (optional utility)
     */
    public void clearBlacklist() {
        blacklistedTokens.clear();
    }
}
