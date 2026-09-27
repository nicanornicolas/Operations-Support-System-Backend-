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
 */
@Component
public class PublicVoucherRateLimiter {

    public static final String RATE_LIMITED = "RATE_LIMITED";
    private static final int MAX_TRACKED_SOURCES = 10_000;

    private final Map<String, Deque<Long>> calls = new ConcurrentHashMap<>();
    private final int maxRequests;
    private final long windowMillis;
    private final LongSupplier clock;

    public PublicVoucherRateLimiter(
            @Value("${hotspot.public-voucher.rate-limit.max-requests:20}") int maxRequests,
            @Value("${hotspot.public-voucher.rate-limit.window-seconds:60}") long windowSeconds) {
        this(maxRequests, windowSeconds, System::currentTimeMillis);
    }

    PublicVoucherRateLimiter(int maxRequests, long windowSeconds, LongSupplier clock) {
        this.maxRequests = maxRequests;
        this.windowMillis = windowSeconds * 1000L;
        this.clock = clock;
    }

    public void check(HttpServletRequest request) {
        check(sourceOf(request));
    }

    void check(String source) {
        if (maxRequests <= 0) {
            return;
        }
        long now = clock.getAsLong();
        Deque<Long> deque = calls.computeIfAbsent(source, k -> new ArrayDeque<>());
        synchronized (deque) {
            while (!deque.isEmpty() && now - deque.peekFirst() >= windowMillis) {
                deque.pollFirst();
            }
            if (deque.size() >= maxRequests) {
                throw new CodedApiException(RATE_LIMITED,
                        "Too many voucher attempts. Please wait a minute and try again.", HttpStatus.TOO_MANY_REQUESTS);
            }
            deque.addLast(now);
        }
        if (calls.size() > MAX_TRACKED_SOURCES) {
            calls.entrySet().removeIf(e -> e.getValue().isEmpty() || now - e.getValue().peekLast() > windowMillis);
        }
    }

    static String sourceOf(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
