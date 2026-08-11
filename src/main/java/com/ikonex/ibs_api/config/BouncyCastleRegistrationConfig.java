package com.ikonex.ibs_api.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.springframework.context.annotation.Configuration;

import java.security.Security;

/**
 * Registers the BouncyCastle JCE provider once at startup so MD4 (NT-Password) and
 * any other BC-backed algorithms are available before the first password hash is
 * computed. Idempotent: skips registration if the provider is already present.
 */
@Slf4j
@Configuration
public class BouncyCastleRegistrationConfig {

    @PostConstruct
    public void registerBouncyCastle() {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
            log.info("BouncyCastle provider registered ({})", BouncyCastleProvider.PROVIDER_NAME);
        } else {
            log.info("BouncyCastle provider already registered ({}), skipping", BouncyCastleProvider.PROVIDER_NAME);
        }
    }
}
