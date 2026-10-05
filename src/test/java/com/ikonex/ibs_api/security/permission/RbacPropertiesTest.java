package com.ikonex.ibs_api.security.permission;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RbacPropertiesTest {

    @Test
    void parsesValuesCaseInsensitively() {
        RbacProperties properties = new RbacProperties();

        ReflectionTestUtils.setField(properties, "enforcement", " shadow ");
        assertEquals(RbacProperties.Enforcement.SHADOW, properties.enforcement());

        ReflectionTestUtils.setField(properties, "enforcement", "enforce");
        assertEquals(RbacProperties.Enforcement.ENFORCE, properties.enforcement());
    }

    @Test
    void unknownValueFailsFastInsteadOfDowngradingToOff() {
        RbacProperties properties = new RbacProperties();
        ReflectionTestUtils.setField(properties, "enforcement", "ENFORCED");

        assertThrows(IllegalStateException.class, properties::enforcement);
    }

    @Test
    void enforceModulesSplitsTrimsAndIgnoresBlanks() {
        RbacProperties properties = new RbacProperties();
        ReflectionTestUtils.setField(properties, "enforceModules", " systemsetup , ,networkdevice ");

        assertEquals(java.util.List.of("systemsetup", "networkdevice"), properties.enforceModules());
    }
}
