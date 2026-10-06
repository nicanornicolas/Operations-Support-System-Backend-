package com.ikonex.ibs_api.networkdevice.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TunnelIpAllocatorTest {

    /** Stands in for vpn_ip_allocation: an insert succeeds only for an address not yet present. */
    private final Set<String> register = new HashSet<>();
    private JdbcTemplate jdbc;
    private WireGuardInterface wireguard;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        wireguard = mock(WireGuardInterface.class);
        when(wireguard.name()).thenReturn("wg0");
        when(jdbc.queryForList(anyString(), eq(String.class))).thenAnswer(call -> new ArrayList<>(register));
        when(jdbc.update(anyString(), any(Object.class), any(Object.class))).thenAnswer(call -> register.add(call.getArgument(1)) ? 1 : 0);
    }

    private TunnelIpAllocator allocator(String base, String pool) {
        return new TunnelIpAllocator(jdbc, base, pool, wireguard);
    }

    @Test
    void newRoutersGetAddressesAwayFromTheHandAssignedOnes() {
        register.addAll(Set.of("10.8.0.1", "10.8.0.2", "10.8.1.11", "10.8.5.1", "10.8.250.1"));
        TunnelIpAllocator allocator = allocator("10.8.0.0/16", "");

        assertEquals("10.8.16.1", allocator.allocate("ztp:a"));
        assertEquals("10.8.16.2", allocator.allocate("ztp:b"));
    }

    @Test
    void neverReturnsAnAddressAlreadyInTheRegister() {
        register.add("10.8.16.1");
        register.add("10.8.16.3");
        TunnelIpAllocator allocator = allocator("10.8.0.0/16", "");

        assertEquals("10.8.16.2", allocator.allocate("a"));
        assertEquals("10.8.16.4", allocator.allocate("b"));
    }

    @Test
    void skipsNetworkAndBroadcastStyleHosts() {
        for (int host = 1; host <= 254; host++) {
            register.add("10.8.16." + host);
        }
        assertEquals("10.8.17.1", allocator("10.8.0.0/16", "").allocate("a"));
    }

    @Test
    void anAddressTakenByAnotherRequestAfterTheReadIsPassedOver() {
        // the read sees an empty register, but the first insert loses to a concurrent request
        when(jdbc.queryForList(anyString(), eq(String.class))).thenReturn(new ArrayList<>());
        register.add("10.8.16.1");

        assertEquals("10.8.16.2", allocator("10.8.0.0/16", "").allocate("a"));
    }

    @Test
    void configuredPoolIsUsedAndExhaustionIsAnError() {
        TunnelIpAllocator allocator = allocator("10.8.0.0/16", "10.8.20.1 - 10.8.20.2");

        assertEquals("10.8.20.1", allocator.allocate("a"));
        assertEquals("10.8.20.2", allocator.allocate("b"));
        assertThrows(IllegalStateException.class, () -> allocator.allocate("c"));
    }

    @Test
    void olderBaseFormatsStillWork() {
        assertEquals("10.20.20.2", allocator("10.20.20", "").allocate("a"));
        assertEquals("192.168.216.2", allocator("192.168.216.0/24", "").allocate("a"));
        assertEquals("10.9.16.1", allocator("10.9", "").allocate("a"));
    }

    @Test
    void invalidSettingsStopStartup() {
        assertThrows(IllegalStateException.class, () -> allocator("10.8.0.0/12", ""));
        assertThrows(IllegalStateException.class, () -> allocator("10.8.0.0/16", "10.9.0.1-10.9.0.9"));
        assertThrows(IllegalStateException.class, () -> allocator("10.8.0.0/16", "10.8.20.9-10.8.20.1"));
    }

    @Test
    void peersOnTheServerAreNeverGivenOut() {
        when(wireguard.peers()).thenReturn(java.util.Map.of(
                "m7CAqELrV0brdd0bCFLO1HxdbY4yTRG7HUMqVP8grXA=", Set.of("10.8.16.1/32", "10.8.16.2/32"),
                "U+ubDYJN7flUYZWsdIheONNQm/jAJaTsRCFlJ0266TY=", Set.of("10.8.0.0/16")));

        assertEquals("10.8.16.3", allocator("10.8.0.0/16", "").allocate("a"));
    }

    @Test
    void anUnreadableInterfaceDoesNotStopAllocation() {
        when(wireguard.peers()).thenThrow(new IllegalStateException("wg show wg0 failed"));

        assertEquals("10.8.16.1", allocator("10.8.0.0/16", "").allocate("a"));
    }
}
