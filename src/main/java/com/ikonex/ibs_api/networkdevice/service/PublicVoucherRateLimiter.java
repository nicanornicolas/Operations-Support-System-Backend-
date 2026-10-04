package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Per-source sliding-window limit for the anonymous voucher endpoints
 * (GET /hotspot/vouchers/{code}, POST /hotspot/vouchers/activate), so short codes
 * cannot be enumerated from one address. In-memory, per instance: a deliberate
 * speed bump, not a distributed limiter.
 * <p>
 * {@code hotspot.public-voucher.rate-limit.max-requests} (default 20) per
 * {@code hotspot.public-voucher.rate-limit.window-seconds} (default 60); 0 disables.
 * Exceeding it is 429 {@code RATE_LIMITED}.
 * <p>
 * The source is {@link HttpServletRequest#getRemoteAddr()}, the same client address
 * SecurityConfig uses (resolved by the forwarded-header handling). It can be spoofed
 * while X-Forwarded-For is taken from the client side, so a second, global window
 * ({@code hotspot.public-voucher.rate-limit.global-max-requests}, default 300 per
 * window; 0 disables) caps the total guessing rate whatever the source.
 */
@Component
public class PublicVoucherRateLimiter {

    public static final String RATE_LIMITED = "RATE_LIMITED";
    static final int MAX_TRACKED_SOURCES = 10_000;

    private final Map<String, Deque<Long>> calls = new ConcurrentHashMap<>();
    private final Deque<Long> global = new ArrayDeque<>();
    private final int maxRequests;
    private final int globalMaxRequests;
    private final long windowMillis;
    private final LongSupplier clock;

    @org.springframework.beans.factory.annotation.Autowired
    public PublicVoucherRateLimiter(
            @Value("${hotspot.public-voucher.rate-limit.max-requests:20}") int maxRequests,
            @Value("${hotspot.public-voucher.rate-limit.window-seconds:60}") long windowSeconds,
            @Value("${hotspot.public-voucher.rate-limit.global-max-requests:300}") int globalMaxRequests) {
        this(maxRequests, windowSeconds, globalMaxRequests, System::currentTimeMillis);
    }

    PublicVoucherRateLimiter(int maxRequests, long windowSeconds, LongSupplier clock) {
        this(maxRequests, windowSeconds, 0, clock);
    }

    PublicVoucherRateLimiter(int maxRequests, long windowSeconds, int globalMaxRequests, LongSupplier clock) {
        this.maxRequests = maxRequests;
        this.globalMaxRequests = globalMaxRequests;
        this.windowMillis = windowSeconds * 1000L;
        this.clock = clock;
    }

    public void check(HttpServletRequest request) {
        check(sourceOf(request));
    }

    void check(String source) {
        long now = clock.getAsLong();
        if (maxRequests > 0) {
            take(calls.computeIfAbsent(source, k -> new ArrayDeque<>()), maxRequests, now);
            if (calls.size() > MAX_TRACKED_SOURCES) {
                evict(now);
            }
        }
        if (globalMaxRequests > 0) {
            take(global, globalMaxRequests, now);
        }
    }

    private void take(Deque<Long> deque, int max, long now) {
        synchronized (deque) {
            while (!deque.isEmpty() && now - deque.peekFirst() >= windowMillis) {
                deque.pollFirst();
            }
            if (deque.size() >= max) {
                throw new CodedApiException(RATE_LIMITED,
                        "Too many voucher attempts. Please wait a minute and try again.", HttpStatus.TOO_MANY_REQUESTS);
            }
            deque.addLast(now);
        }
    }

    /**
     * Drops sources whose last call left the window (each deque read under its own lock).
     * If every tracked source is still active (a flood of spoofed addresses), the map is
     * cleared: memory stays bounded and the global window still caps the guessing rate.
     */
    private synchronized void evict(long now) {
        if (calls.size() <= MAX_TRACKED_SOURCES) {
            return;
        }
        calls.entrySet().removeIf(e -> {
            Deque<Long> d = e.getValue();
            synchronized (d) {
                Long last = d.peekLast();
                return last == null || now - last >= windowMillis;
            }
        });
        if (calls.size() > MAX_TRACKED_SOURCES) {
            calls.clear();
        }
    }

    static String sourceOf(HttpServletRequest request) {
        // Never the raw leftmost X-Forwarded-For entry: that is whatever the client sent.
        return request.getRemoteAddr();
    }
}
