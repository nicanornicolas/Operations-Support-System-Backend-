package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory {@code companies.id <-> companies.code} map (blueprint 13.8).
 * Codes are matched case- and whitespace-insensitively, the same rule the
 * database sync trigger uses ({@code lower(btrim(code))}), so Java and SQL
 * never disagree about which tenant a code names.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantRegistry {

    /** Static handle for the legacy static facade only; removed with it in R4. */
    private static volatile TenantRegistry instance;

    private final CompanyRepository companyRepository;

    private final Map<UUID, String> idToCode = new ConcurrentHashMap<>();
    private final Map<String, UUID> codeToId = new ConcurrentHashMap<>();
    private volatile boolean loaded;
    private Thread loading;

    @PostConstruct
    void publishInstance() {
        instance = this;
    }

    @PreDestroy
    void unpublishInstance() {
        if (instance == this) {
            instance = null;
        }
    }

    /** Legacy-facade lookup; null when the registry is not up or the code is unknown. */
    public static UUID lookupId(String code) {
        TenantRegistry registry = instance;
        return registry == null ? null : registry.getId(code);
    }

    public String getCode(UUID tenantId) {
        ensureLoaded();
        return tenantId == null ? null : idToCode.get(tenantId);
    }

    public UUID getId(String code) {
        ensureLoaded();
        String key = normalize(code);
        return key == null ? null : codeToId.get(key);
    }

    /**
     * Scheduled jobs start before {@link ApplicationReadyEvent}. A job that asked for a
     * company in that gap got "unknown" and skipped its records (2026-10-12: the first
     * router telemetry cycle after every start skipped every router). The first lookup
     * loads the companies if the start-up refresh has not run yet.
     */
    private void ensureLoaded() {
        if (!loaded) {
            synchronized (this) {
                // the load itself may come back here (the connection it uses asks for a
                // company): the loading thread goes on with what is loaded so far
                if (!loaded && loading != Thread.currentThread()) {
                    loading = Thread.currentThread();
                    try {
                        refresh();
                    } finally {
                        loading = null;
                    }
                }
            }
        }
    }

    public void register(UUID tenantId, String code) {
        String key = normalize(code);
        if (tenantId == null || key == null) {
            return;
        }
        idToCode.put(tenantId, code.trim());
        codeToId.put(key, tenantId);
        log.debug("Tenant registered: id={} code={}", tenantId, code);
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void refresh() {
        // Loaded first, removed after: a lookup during a refresh never sees an empty registry.
        java.util.Set<UUID> ids = new java.util.HashSet<>();
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Company company : companyRepository.findAll()) {
            register(company.getId(), company.getCode());
            String key = normalize(company.getCode());
            if (company.getId() != null && key != null) {
                ids.add(company.getId());
                keys.add(key);
            }
        }
        idToCode.keySet().retainAll(ids);
        codeToId.keySet().retainAll(keys);
        loaded = true;
        log.info("TenantRegistry refreshed with {} entries", idToCode.size());
    }

    @EventListener(TenantProvisionedEvent.class)
    public void onTenantProvisioned(TenantProvisionedEvent event) {
        register(event.tenantId(), event.code());
    }

    static String normalize(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return code.trim().toLowerCase(Locale.ROOT);
    }
}
