package com.ikonex.ibs_api.networkdevice.client;

import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RouterConnectGuardTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-10-19T06:44:13Z"));
    private final Clock clock = new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    };
    private final RouterConnectGuard guard = new RouterConnectGuard(clock, Duration.ofSeconds(30));

    @Test
    void aRouterThatDidNotAnswerIsHeldOffWithTheTimesInNairobiTime() {
        guard.record("10.8.1.11", 8728, new SocketTimeoutException("Connect timed out"));

        assertThatThrownBy(() -> guard.check("10.8.1.11", 8728))
                .isInstanceOf(RouterConnectGuard.RouterSilentException.class)
                .isInstanceOf(ConnectException.class)
                .hasMessage("no answer at 09:44:13, not retried before 09:44:43");
    }

    @Test
    void theHoldOffEndsAfterThirtySeconds() {
        guard.record("10.8.1.11", 8728, new NoRouteToHostException("No route to host"));

        now.set(now.get().plusSeconds(29));
        assertThatThrownBy(() -> guard.check("10.8.1.11", 8728))
                .isInstanceOf(RouterConnectGuard.RouterSilentException.class);

        now.set(now.get().plusSeconds(1));
        assertThatCode(() -> guard.check("10.8.1.11", 8728)).doesNotThrowAnyException();
    }

    @Test
    void aSuccessfulConnectClearsTheHoldOffAtOnce() {
        guard.record("10.8.1.11", 8728, new SocketTimeoutException("Connect timed out"));
        guard.record("10.8.1.11", 8728, null);

        assertThatCode(() -> guard.check("10.8.1.11", 8728)).doesNotThrowAnyException();
    }

    @Test
    void aRefusedConnectIsNotHeldOffBecauseItIsAlreadyInstant() {
        guard.record("10.8.1.11", 8728, new ConnectException("Connection refused"));

        assertThatCode(() -> guard.check("10.8.1.11", 8728)).doesNotThrowAnyException();
    }

    @Test
    void onlyThatAddressAndPortAreHeldOff() {
        guard.record("10.8.1.11", 8728, new SocketTimeoutException("Connect timed out"));

        assertThatCode(() -> guard.check("10.8.1.12", 8728)).doesNotThrowAnyException();
        assertThatCode(() -> guard.check("10.8.1.11", 8729)).doesNotThrowAnyException();
    }

    @Test
    void aTurnedAwayAttemptDoesNotRestartTheHoldOff() {
        assertThat(RouterConnectGuard.isNoAnswer(new RouterConnectGuard.RouterSilentException("held off"))).isFalse();
    }

    @Test
    void bothRouterClientsAreTurnedAwayWithoutTouchingTheNetwork() {
        // TEST-NET-3: never routed, so only the guard can make this fail fast
        String host = "203.0.113.9";
        RouterConnectGuard.shared().record(host, 8728, new SocketTimeoutException("Connect timed out"));
        try {
            long start = System.nanoTime();
            assertThatThrownBy(() -> new MikrotikConnection(host, 8728, 10_000))
                    .isInstanceOf(RouterConnectGuard.RouterSilentException.class);
            assertThatThrownBy(() -> new MikrotikClient().connect(host, 8728, "admin", "secret"))
                    .hasMessageContaining("Failed to connect to MikroTik at 203.0.113.9:8728 - no answer at");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        } finally {
            RouterConnectGuard.shared().record(host, 8728, null);
        }
    }
}
