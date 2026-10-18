package com.ikonex.ibs_api.analytics.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Africa's Talking SMS credit balance for the dashboards, kept off the request path.
 * <p>
 * The cockpit used to call Africa's Talking on every page load, inside its transaction, so a
 * slow reply held the page and a database connection. Now a page gets the last balance read
 * at once; when that reading is older than {@link #FRESH_FOR}, one background refresh starts and
 * the next page load sees its result. The refresh uses no database connection.
 * </p>
 */
@Slf4j
@Component
public class SmsCreditBalanceCache {

    static final Duration FRESH_FOR = Duration.ofMinutes(5);
    private static final Pattern BALANCE_IN_TEXT = Pattern.compile("\"balance\"\\s*:\\s*\"?([0-9.]+)\"?");

    private record Reading(Integer balance, Instant readAt) {
    }

    private final RestTemplate restTemplate;
    private final Clock clock;
    private final ExecutorService refresher;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, Reading> readings = new ConcurrentHashMap<>();
    private final Set<String> refreshing = ConcurrentHashMap.newKeySet();

    @Autowired
    public SmsCreditBalanceCache(RestTemplate restTemplate) {
        this(restTemplate, Clock.systemUTC(), Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "sms-balance-refresh");
            t.setDaemon(true);
            return t;
        }));
    }

    SmsCreditBalanceCache(RestTemplate restTemplate, Clock clock, ExecutorService refresher) {
        this.restTemplate = restTemplate;
        this.clock = clock;
        this.refresher = refresher;
    }

    /**
     * The last balance read for this account, or null when none has been read yet. Never waits
     * on Africa's Talking: a missing or stale reading only schedules a refresh.
     */
    public Integer balance(String username, String apiKey) {
        Reading last = readings.get(username);
        if (last == null || last.readAt().plus(FRESH_FOR).isBefore(clock.instant())) {
            refreshInBackground(username, apiKey);
        }
        return last == null ? null : last.balance();
    }

    private void refreshInBackground(String username, String apiKey) {
        if (!refreshing.add(username)) {
            return; // one refresh per account at a time
        }
        try {
            refresher.execute(() -> {
                try {
                    Integer balance = fetch(username, apiKey);
                    if (balance != null) {
                        readings.put(username, new Reading(balance, clock.instant()));
                    }
                } finally {
                    refreshing.remove(username);
                }
            });
        } catch (RuntimeException e) {
            refreshing.remove(username);
            log.debug("SMS balance refresh not started: {}", e.getMessage());
        }
    }

    private Integer fetch(String username, String apiKey) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("apiKey", apiKey);
            String url = "https://api.africastalking.com/version1/application?username="
                    + URLEncoder.encode(username, StandardCharsets.UTF_8);
            ResponseEntity<String> response = restTemplate.exchange(
                    url, HttpMethod.GET, new HttpEntity<>(headers), String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                return null;
            }
            return parseBalance(response.getBody());
        } catch (Exception e) {
            log.debug("SMS balance not read: {}", e.getMessage());
            return null;
        }
    }

    Integer parseBalance(String body) {
        try {
            Object balance = findBalance(mapper.readValue(body, Map.class));
            if (balance instanceof Number n) {
                return n.intValue();
            }
            if (balance instanceof String s) {
                return Integer.parseInt(s.trim());
            }
        } catch (Exception ignored) {
            // fall through to the text match
        }
        try {
            Matcher m = BALANCE_IN_TEXT.matcher(body);
            if (m.find()) {
                String digits = m.group(1).replaceAll("[^0-9]", "");
                if (!digits.isBlank()) {
                    return Integer.parseInt(digits);
                }
            }
        } catch (Exception ignored) {
            // no balance in the reply
        }
        return null;
    }

    private Object findBalance(Map<?, ?> map) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() != null && "balance".equalsIgnoreCase(entry.getKey().toString())) {
                return entry.getValue();
            }
            if (entry.getValue() instanceof Map<?, ?> nested) {
                Object found = findBalance(nested);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
