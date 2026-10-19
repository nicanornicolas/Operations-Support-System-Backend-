package com.ikonex.ibs_api.networkdevice.client;

import java.io.IOException;
import java.net.ConnectException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers, per router address, the last time a RouterOS API connect got no answer, and
 * turns away further connects to that address for a short while without touching the network.
 *
 * <p>A web request holds its database connection until it answers (open-in-view), so every
 * request that waited out a connect to a powered-off or tunnel-less router held one of the
 * pool's few connections for the whole wait; a handful of portal and router-page requests to
 * dead sites left the dashboards waiting for a connection (19 Oct). Background jobs try each
 * router every 30-60 s, so a router that comes back is let through again within one window.
 *
 * <p>Only "no answer" counts (timeout, no route). A refused connect is already instant.
 */
public final class RouterConnectGuard {

    /** Long enough to cover a SYN lost twice over a Starlink-backed tunnel; a live router answers in well under a second. */
    public static final int CONNECT_TIMEOUT_MS = 4_000;

    static final Duration HOLD_OFF = Duration.ofSeconds(30);

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
            .withZone(ZoneId.of("Africa/Nairobi"));

    private static final RouterConnectGuard SHARED = new RouterConnectGuard(Clock.systemUTC(), HOLD_OFF);

    private final Clock clock;
    private final Duration holdOff;
    private final Map<String, Instant> silentSince = new ConcurrentHashMap<>();

    RouterConnectGuard(Clock clock, Duration holdOff) {
        this.clock = clock;
        this.holdOff = holdOff;
    }

    public static RouterConnectGuard shared() {
        return SHARED;
    }

    /** Thrown instead of connecting while an address is held off. */
    public static final class RouterSilentException extends ConnectException {
        RouterSilentException(String message) {
            super(message);
        }
    }

    /** Throws {@link RouterSilentException} when the address did not answer within the hold-off. */
    public void check(String host, int port) throws RouterSilentException {
        Instant failedAt = silentSince.get(key(host, port));
        if (failedAt == null) {
            return;
        }
        Instant retryAt = failedAt.plus(holdOff);
        if (clock.instant().isBefore(retryAt)) {
            throw new RouterSilentException("no answer at " + TIME.format(failedAt)
                    + ", not retried before " + TIME.format(retryAt));
        }
    }

    /** Records the outcome of a real connect attempt. */
    public void record(String host, int port, IOException failure) {
        if (failure == null) {
            silentSince.remove(key(host, port));
        } else if (isNoAnswer(failure)) {
            silentSince.put(key(host, port), clock.instant());
        }
    }

    static boolean isNoAnswer(IOException failure) {
        if (failure instanceof RouterSilentException) {
            return false;
        }
        String message = failure.getMessage() == null ? "" : failure.getMessage().toLowerCase();
        return !message.contains("refused");
    }

    private static String key(String host, int port) {
        return host + ":" + port;
    }
}
