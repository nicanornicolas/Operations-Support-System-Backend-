package com.ikonex.ibs_api.tv.security;

import com.ikonex.ibs_api.tv.exception.TvApiException;
import com.ikonex.ibs_api.tv.exception.TvErrorCodes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory token buckets for the public TV endpoints (per JVM; limits multiply
 * by the number of API instances). Limits, all configurable:
 * <pre>
 * tv.rate-limit.verify-per-ip-per-minute        10
 * tv.rate-limit.initiate-per-ip-per-minute       5
 * tv.rate-limit.initiate-per-mac-per-hour        6
 * tv.rate-limit.initiate-per-payer-per-hour      6
 * tv.rate-limit.initiate-per-scope-per-hour      6   (portal token binding / JWT user)
 * </pre>
 * Exceeding one gives 429 {@code TV_RATE_LIMITED} with {@code data.retryAfterSeconds}
 * and {@code data.limit}. A 0 or negative limit disables that bucket.
 */
@Slf4j
@Component
public class TvRateLimiter {

    static final int MAX_BUCKETS = 100_000;
    private static final long SWEEP_INTERVAL_MS = 10_000;
    private volatile long lastSweepMs;

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final Clock clock;

    @Value("${tv.rate-limit.verify-per-ip-per-minute:10}")
    int verifyPerIpPerMinute = 10;
    @Value("${tv.rate-limit.initiate-per-ip-per-minute:5}")
    int initiatePerIpPerMinute = 5;
    @Value("${tv.rate-limit.initiate-per-mac-per-hour:6}")
    int initiatePerMacPerHour = 6;
    @Value("${tv.rate-limit.initiate-per-payer-per-hour:6}")
    int initiatePerPayerPerHour = 6;
    @Value("${tv.rate-limit.initiate-per-scope-per-hour:6}")
    int initiatePerScopePerHour = 6;

    @Autowired
    public TvRateLimiter() {
        this(Clock.systemUTC());
    }

    TvRateLimiter(Clock clock) {
        this.clock = clock;
    }

    public void checkVerify(String clientIp) {
        acquire("verify:ip:" + clientIp, verifyPerIpPerMinute, Duration.ofMinutes(1), "verify-per-ip");
    }

    /** Charged only when a new STK push is about to be sent (replays are free). */
    public void checkInitiate(String clientIp, String mac, String payerPhone, String scope) {
        acquire("init:ip:" + clientIp, initiatePerIpPerMinute, Duration.ofMinutes(1), "initiate-per-ip");
        acquire("init:mac:" + mac, initiatePerMacPerHour, Duration.ofHours(1), "initiate-per-mac");
        acquire("init:payer:" + payerPhone, initiatePerPayerPerHour, Duration.ofHours(1), "initiate-per-payer");
        acquire("init:scope:" + scope, initiatePerScopePerHour, Duration.ofHours(1), "initiate-per-scope");
    }

    void acquire(String key, int capacity, Duration period, String limitName) {
        if (capacity <= 0) {
            return;
        }
        long now = clock.millis();
        if (buckets.size() > MAX_BUCKETS && now - lastSweepMs > SWEEP_INTERVAL_MS) {
            evictFull(now);
        }
        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(capacity, now));
        long waitMs = bucket.tryTake(capacity, period.toMillis(), now);
        if (waitMs > 0) {
            log.warn("[TV-RATE-LIMIT] {} exceeded for {}", limitName, key.replaceAll("\\d(?=\\d{3})", "*"));
            throw new TvApiException(HttpStatus.TOO_MANY_REQUESTS, TvErrorCodes.RATE_LIMITED,
                    "Too many requests; wait and try again",
                    Map.of("retryAfterSeconds", String.valueOf(Math.max(1, (waitMs + 999) / 1000)), "limit", limitName));
        }
    }

    /**
     * A bucket idle for longer than its period (at most 1 h) is full again, so dropping it
     * is lossless. Sweeps are throttled so a flood of new keys does not make every request
     * walk the map. If the map is still over the cap after a sweep (keys minted faster than
     * they age out), it is cleared: memory stays bounded, and the money-relevant limits
     * (open payments per MAC / payer) are enforced in the database, not here.
     */
    private synchronized void evictFull(long now) {
        if (now - lastSweepMs <= SWEEP_INTERVAL_MS) {
            return;
        }
        lastSweepMs = now;
        buckets.entrySet().removeIf(e -> e.getValue().idleSince(now) > Duration.ofHours(1).toMillis());
        if (buckets.size() > MAX_BUCKETS) {
            log.warn("[TV-RATE-LIMIT] {} active buckets after eviction; clearing (key flood)", buckets.size());
            buckets.clear();
        }
    }

    /** Continuous-refill token bucket. */
    static final class Bucket {
        private double tokens;
        private long updatedAt;

        Bucket(int capacity, long now) {
            this.tokens = capacity;
            this.updatedAt = now;
        }

        /** @return 0 when a token was taken, else milliseconds until one is available */
        synchronized long tryTake(int capacity, long periodMs, long now) {
            double ratePerMs = (double) capacity / periodMs;
            tokens = Math.min(capacity, tokens + (now - updatedAt) * ratePerMs);
            updatedAt = now;
            if (tokens >= 1) {
                tokens -= 1;
                return 0;
            }
            return (long) Math.ceil((1 - tokens) / ratePerMs);
        }

        synchronized long idleSince(long now) {
            return now - updatedAt;
        }
    }
}
