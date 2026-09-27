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
        return tenantId == null ? null : idToCode.get(tenantId);
    }

    public UUID getId(String code) {
        String key = normalize(code);
        return key == null ? null : codeToId.get(key);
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
    public void refresh() {
        idToCode.clear();
        codeToId.clear();
        for (Company company : companyRepository.findAll()) {
            register(company.getId(), company.getCode());
        }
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
