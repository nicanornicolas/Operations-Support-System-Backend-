package com.ikonex.ibs_api.security;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Verifies the RB-0 startup assertion is actually wired: constructing the (no-dependency)
 * component must run {@code @PostConstruct} registry validation. Uses a focused context
 * rather than the full Spring Boot context, which does not load in this project's test setup.
 */
class RoleKeysStartupValidatorTest {

    @Test
    void registryValidationRunsAtContextStartup() {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(RoleKeysStartupValidator.class)) {
            assertNotNull(context.getBean(RoleKeysStartupValidator.class));
        }
    }
}
