package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Failed "already paid" attempts per phone number: after {@code max-failures} wrong M-Pesa codes
 * in {@code window-minutes} the number is paused for the rest of the window, so codes cannot be
 * guessed for someone's number. Successes are not counted. In-memory, per instance, like
 * {@link PublicVoucherRateLimiter}, which also limits these requests per address.
 */
@Component
public class ReconnectAttemptLimiter {

    public static final String TOO_MANY_ATTEMPTS = "TOO_MANY_ATTEMPTS";
    static final int MAX_TRACKED_PHONES = 10_000;

    private final Map<String, Deque<Long>> failures = new ConcurrentHashMap<>();
    private final int maxFailures;
    private final long windowMillis;
    private final LongSupplier clock;

    @org.springframework.beans.factory.annotation.Autowired
    public ReconnectAttemptLimiter(@Value("${hotspot.reconnect.max-failures:5}") int maxFailures,
                                   @Value("${hotspot.reconnect.window-minutes:15}") long windowMinutes) {
        this(maxFailures, windowMinutes, System::currentTimeMillis);
    }

    ReconnectAttemptLimiter(int maxFailures, long windowMinutes, LongSupplier clock) {
        this.maxFailures = maxFailures;
        this.windowMillis = windowMinutes * 60_000L;
        this.clock = clock;
    }

    /** Refuses the attempt when the number has used up its failures for now. */
    public void requireAllowed(String phone) {
        if (maxFailures <= 0 || phone == null) {
            return;
        }
        Deque<Long> deque = failures.get(phone);
        if (deque == null) {
            return;
        }
        synchronized (deque) {
            prune(deque, clock.getAsLong());
            if (deque.size() >= maxFailures) {
                throw new CodedApiException(TOO_MANY_ATTEMPTS,
                        "Too many tries for this phone number. Please wait 15 minutes, then check the M-Pesa code "
                                + "in your SMS and try again.", HttpStatus.TOO_MANY_REQUESTS);
            }
        }
    }

    public void failed(String phone) {
        if (maxFailures <= 0 || phone == null) {
            return;
        }
        if (failures.size() > MAX_TRACKED_PHONES) {
            failures.clear();
        }
        Deque<Long> deque = failures.computeIfAbsent(phone, k -> new ArrayDeque<>());
        synchronized (deque) {
            prune(deque, clock.getAsLong());
            deque.addLast(clock.getAsLong());
        }
    }

    private void prune(Deque<Long> deque, long now) {
        while (!deque.isEmpty() && now - deque.peekFirst() >= windowMillis) {
            deque.pollFirst();
        }
    }
}
