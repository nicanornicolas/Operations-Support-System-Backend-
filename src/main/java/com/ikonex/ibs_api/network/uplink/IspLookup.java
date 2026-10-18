package com.ikonex.ibs_api.network.uplink;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The internet provider behind a router's public address, from ipinfo.io ("AS14593 Space
 * Exploration Technologies Corporation"), kept {@link #KEEP_FOR} per address (owner, 18 Oct).
 * A router's public address changes rarely, so this is a handful of lookups a day. A failed
 * lookup returns null and is retried after {@link #RETRY_AFTER}; private and carrier-grade NAT
 * addresses are never looked up.
 */
@Slf4j
@Component
public class IspLookup {

    static final Duration KEEP_FOR = Duration.ofHours(24);
    static final Duration RETRY_AFTER = Duration.ofMinutes(30);
    private static final Pattern ASN = Pattern.compile("^AS(\\d+)\\s+(.*)$");
    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.\\d{1,3}\\.\\d{1,3}$");

    /** Short names for the providers seen on our sites on 18 Oct; any other is shown as ipinfo.io names it. */
    private static final Map<String, String> KNOWN = Map.of(
            "14593", "Starlink",
            "33771", "Safaricom",
            "36866", "Jamii Telecom (Faiba)",
            "329255", "Telcoptics");

    private record Entry(String provider, Instant until) {
    }

    private final RestTemplate http;
    private final Clock clock;
    private final String token;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public IspLookup(@Value("${uplink.ipinfo-token:${IPINFO_TOKEN:}}") String token) {
        this(timeLimited(), Clock.systemUTC(), token);
    }

    IspLookup(RestTemplate http, Clock clock, String token) {
        this.http = http;
        this.clock = clock;
        this.token = token == null ? "" : token.trim();
    }

    /** The provider's name, or null when unknown (lookup failed, private address, no address). */
    public String providerOf(String ip) {
        if (ip == null || !isPublicIpv4(ip)) {
            return null;
        }
        Instant now = clock.instant();
        Entry hit = cache.get(ip);
        if (hit != null && hit.until().isAfter(now)) {
            return hit.provider();
        }
        String provider = fetch(ip);
        cache.put(ip, new Entry(provider, now.plus(provider == null ? RETRY_AFTER : KEEP_FOR)));
        return provider;
    }

    private String fetch(String ip) {
        try {
            String url = "https://ipinfo.io/" + ip + "/org" + (token.isEmpty() ? "" : "?token=" + token);
            String body = http.getForObject(url, String.class);
            return shortName(body);
        } catch (Exception e) {
            log.debug("[UPLINK] provider of {} not found: {}", ip, e.getMessage());
            return null;
        }
    }

    /** "AS14593 Space Exploration Technologies Corporation" -> "Starlink"; an unknown AS keeps its name. */
    static String shortName(String org) {
        if (org == null || org.isBlank()) {
            return null;
        }
        String text = org.trim();
        Matcher m = ASN.matcher(text);
        if (!m.matches()) {
            return text.length() > 120 ? text.substring(0, 120) : text;
        }
        String known = KNOWN.get(m.group(1));
        String name = known != null ? known : m.group(2).trim();
        return name.length() > 120 ? name.substring(0, 120) : name;
    }

    static boolean isPublicIpv4(String ip) {
        Matcher m = IPV4.matcher(ip);
        if (!m.matches()) {
            return false;
        }
        int a = Integer.parseInt(m.group(1));
        int b = Integer.parseInt(m.group(2));
        return !(a == 10 || a == 127 || a == 0 || a >= 224
                || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 168)
                || (a == 169 && b == 254)
                || (a == 100 && b >= 64 && b <= 127));
    }

    private static RestTemplate timeLimited() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3_000);
        factory.setReadTimeout(5_000);
        return new RestTemplate(factory);
    }
}
