package com.ikonex.ibs_api.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import java.util.Arrays;

@Slf4j
@Configuration
public class SecuritySecretStartupValidator {
    private final Environment environment;

    @Value("${jwt.secret:}")
    private String jwtSecret;

    @Value("${radius.coa.default-secret:}")
    private String radiusCoaSecret;

    @Value("${encryption.secret-key:${ENCRYPTION_SECRET_KEY:}}")
    private String encryptionKey;

    public SecuritySecretStartupValidator(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    public void validateProductionSecrets() {
        boolean isProd = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        if (isProd) {
            log.info("Executing Production Security Secret Validation...");
            if (jwtSecret == null || jwtSecret.trim().isEmpty()) {
                throw new IllegalStateException(
                    "FATAL: 'JWT_SECRET' environment variable is missing. Application cannot start safely in production.");
            }
            if (jwtSecret.length() < 32) {
                throw new IllegalStateException(
                    "FATAL: 'JWT_SECRET' must be at least 256 bits (32+ characters or Base64 encoded).");
            }
            if (radiusCoaSecret == null || radiusCoaSecret.trim().isEmpty()) {
                throw new IllegalStateException(
                    "FATAL: 'RADIUS_COA_DEFAULT_SECRET' environment variable is missing.");
            }
            if (encryptionKey == null || encryptionKey.trim().isEmpty()) {
                throw new IllegalStateException(
                    "FATAL: 'ENCRYPTION_SECRET_KEY' environment variable is missing. Database passwords cannot be decrypted.");
            }
            if (encryptionKey.length() != 16 && encryptionKey.length() != 24 && encryptionKey.length() != 32) {
                throw new IllegalStateException(
                    "FATAL: 'ENCRYPTION_SECRET_KEY' must be exactly 16, 24, or 32 characters for AES encryption.");
            }
            log.info("Production Security Secret Validation PASSED. All cryptographic keys are loaded.");
        } else {
            log.warn("Non-production profile active. Skipping strict security secret validation.");
        }
    }
}
