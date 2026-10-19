package com.ikonex.ibs_api.analytics.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SmsCreditBalanceCacheTest {

    /** Runs submitted work only when told to, so a test can see what the page gets before and after. */
    static class ManualExecutor extends AbstractExecutorService {
        final List<Runnable> queued = new ArrayList<>();

        @Override public void execute(Runnable command) { queued.add(command); }
        void runAll() { List<Runnable> now = new ArrayList<>(queued); queued.clear(); now.forEach(Runnable::run); }
        @Override public void shutdown() { }
        @Override public List<Runnable> shutdownNow() { return List.of(); }
        @Override public boolean isShutdown() { return false; }
        @Override public boolean isTerminated() { return false; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
    }

    static class MovableClock extends Clock {
        Instant now = Instant.parse("2026-10-18T08:00:00Z");
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private final RestTemplate rest = mock(RestTemplate.class);
    private final ManualExecutor executor = new ManualExecutor();
    private final MovableClock clock = new MovableClock();
    private final SmsCreditBalanceCache cache = new SmsCreditBalanceCache(rest, clock, executor);

    private void replies(String body) {
        when(rest.exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(body));
    }

    @Test
    void firstPageGetsNoBalanceAndNeverWaitsOnTheProvider() {
        replies("{\"UserData\":{\"balance\":\"1234\"}}");

        assertThat(cache.balance("ikonex", "key")).isNull();
        verify(rest, never()).exchange(anyString(), any(), any(HttpEntity.class), eq(String.class));
        assertThat(executor.queued).hasSize(1);
    }

    @Test
    void nextPageGetsTheBalanceReadInTheBackground() {
        replies("{\"UserData\":{\"balance\":\"1234\"}}");
        cache.balance("ikonex", "key");
        executor.runAll();

        assertThat(cache.balance("ikonex", "key")).isEqualTo(1234);
        assertThat(executor.queued).isEmpty();
    }

    @Test
    void oneRefreshAtATimePerAccount() {
        replies("{\"balance\":50}");
        cache.balance("ikonex", "key");
        cache.balance("ikonex", "key");
        cache.balance("ikonex", "key");

        assertThat(executor.queued).hasSize(1);
    }

    @Test
    void staleReadingIsStillShownWhileItRefreshes() {
        replies("{\"balance\":50}");
        cache.balance("ikonex", "key");
        executor.runAll();

        clock.now = clock.now.plus(SmsCreditBalanceCache.FRESH_FOR).plus(Duration.ofSeconds(1));
        assertThat(cache.balance("ikonex", "key")).isEqualTo(50);
        assertThat(executor.queued).hasSize(1);
    }

    @Test
    void aFailedReadKeepsTheLastBalanceAndAllowsAnotherTry() {
        replies("{\"balance\":50}");
        cache.balance("ikonex", "key");
        executor.runAll();

        when(rest.exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new ResourceAccessException("read timed out"));
        clock.now = clock.now.plus(Duration.ofMinutes(6));
        cache.balance("ikonex", "key");
        executor.runAll();

        assertThat(cache.balance("ikonex", "key")).isEqualTo(50);
        assertThat(executor.queued).hasSize(1);
        verify(rest, times(2)).exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void parsesTheShapesTheOldCodeAccepted() {
        assertThat(cache.parseBalance("{\"UserData\":{\"balance\":\"870\"}}")).isEqualTo(870);
        assertThat(cache.parseBalance("{\"balance\":12}")).isEqualTo(12);
        assertThat(cache.parseBalance("not json \"balance\": \"99\"")).isEqualTo(99);
        assertThat(cache.parseBalance("{\"other\":1}")).isNull();
    }
}
