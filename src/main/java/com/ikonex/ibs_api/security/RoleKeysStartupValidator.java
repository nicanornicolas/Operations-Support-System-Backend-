package com.ikonex.ibs_api.security;

import com.ikonex.ibs_api.systemsetup.RoleKeys;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

/**
 * Fails application startup if the RB-0 role registry is inconsistent (alias collision,
 * duplicate role_key, or a key without a constant). No dependencies, so it is safe to
 * wire into the existing context.
 */
@Component
public class RoleKeysStartupValidator {

    @PostConstruct
    void validateRegistry() {
        RoleKeys.validate();
    }
}
