package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Records where database work starts without a company binding. Each distinct origin
 * (endpoint or thread) is logged once as {@code TENANCY_UNBOUND}; the rest is counted.
 * The list of origins is what must be bound before row-level security (R3).
 */
@Slf4j
@Component
public class TenantBindingMonitor {

    private static final int MAX_ORIGINS = 500;

    private final Map<String, AtomicLong> unbound = new ConcurrentHashMap<>();
    private volatile boolean enforcing;

    /** Startup work (migrations, seeders) is never refused; ENFORCE applies once the app is ready. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        enforcing = true;
    }

    public boolean isEnforcing() {
        return enforcing;
    }

    public void recordUnbound() {
        String origin = origin();
        AtomicLong counter = unbound.get(origin);
        if (counter == null) {
            if (unbound.size() >= MAX_ORIGINS) {
                return;
            }
            AtomicLong created = new AtomicLong();
            counter = unbound.putIfAbsent(origin, created);
            if (counter == null) {
                counter = created;
                // A signed-in caller without a binding is a gap in the request filter;
                // anonymous endpoints and background threads are the expected to-do list.
                if (SecurityUtils.getCurrentUser() != null) {
                    log.warn("TENANCY_UNBOUND origin=\"{}\" caller=authenticated", origin);
                } else {
                    log.info("TENANCY_UNBOUND origin=\"{}\" caller=none", origin);
                }
            }
        }
        counter.incrementAndGet();
    }

    /** Origin -> number of unbound connection uses since startup. */
    public Map<String, Long> snapshot() {
        Map<String, Long> copy = new TreeMap<>();
        unbound.forEach((origin, count) -> copy.put(origin, count.get()));
        return copy;
    }

    private static String origin() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            return request.getMethod() + " " + collapseIds(request.getRequestURI());
        }
        return "thread:" + Thread.currentThread().getName().replaceAll("\\d+", "N");
    }

    /** /customers/42 and /payments/3f2a…-uuid become /customers/{id} and /payments/{id}. */
    static String collapseIds(String path) {
        if (path == null) {
            return "";
        }
        return path.replaceAll("/[0-9a-fA-F]{8}-[0-9a-fA-F-]{27}(?=/|$)", "/{id}")
                .replaceAll("/\\d+(?=/|$)", "/{id}");
    }
}
