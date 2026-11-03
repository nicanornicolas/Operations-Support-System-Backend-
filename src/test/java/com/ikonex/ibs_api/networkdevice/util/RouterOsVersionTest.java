package com.ikonex.ibs_api.networkdevice.util;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class RouterOsVersionTest {

    @Test
    void readsWhatRouterOsPrints() {
        assertEquals(Optional.of(new RouterOsVersion(7, 20)), RouterOsVersion.parse("7.20.8 (stable)"));
        assertEquals(Optional.of(new RouterOsVersion(7, 20)), RouterOsVersion.parse("7.20.8"));
        assertEquals(Optional.of(new RouterOsVersion(7, 17)), RouterOsVersion.parse("7.17rc3"));
        assertEquals(Optional.of(new RouterOsVersion(6, 49)), RouterOsVersion.parse("6.49.20 (long-term)"));
    }

    @Test
    void anythingElseIsUnknown() {
        assertTrue(RouterOsVersion.parse(null).isEmpty());
        assertTrue(RouterOsVersion.parse("").isEmpty());
        assertTrue(RouterOsVersion.parse("stable").isEmpty());
    }

    @Test
    void sevenFourteenIsTheOldestForProvisioning() {
        assertTrue(new RouterOsVersion(7, 14).supportsZtp());
        assertTrue(new RouterOsVersion(7, 20).supportsZtp());
        assertTrue(new RouterOsVersion(8, 0).supportsZtp());
        assertFalse(new RouterOsVersion(7, 13).supportsZtp());
        assertFalse(new RouterOsVersion(6, 49).supportsZtp());
    }
}
