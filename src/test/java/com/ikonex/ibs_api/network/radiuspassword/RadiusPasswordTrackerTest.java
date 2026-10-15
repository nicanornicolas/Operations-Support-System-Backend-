package com.ikonex.ibs_api.network.radiuspassword;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

class RadiusPasswordTrackerTest {

    @Test
    void fingerprintIsTheOneTheOpsScriptsPrint() {
        // printf %s abc | sha256sum | cut -c1-8
        assertEquals("ba7816bf", RadiusPasswordTracker.fingerprint("abc"));
        assertNull(RadiusPasswordTracker.fingerprint(" "));
    }

    @Test
    void aRouterGivenAnotherPasswordIsOutOfDateAndOneNeverRecordedIsUnknown() {
        RadiusPasswordTracker tracker = new RadiusPasswordTracker(mock(org.springframework.jdbc.core.JdbcTemplate.class), "abc");
        assertEquals(RadiusPasswordTracker.Status.CURRENT, tracker.statusOf("ba7816bf"));
        assertEquals(RadiusPasswordTracker.Status.OUT_OF_DATE, tracker.statusOf("84c5ac2a"));
        assertEquals(RadiusPasswordTracker.Status.UNKNOWN, tracker.statusOf(null));
    }

    @Test
    void withNoPasswordConfiguredNothingIsClaimed() {
        RadiusPasswordTracker tracker = new RadiusPasswordTracker(mock(org.springframework.jdbc.core.JdbcTemplate.class), "");
        assertEquals(RadiusPasswordTracker.Status.UNKNOWN, tracker.statusOf("ba7816bf"));
    }
}
