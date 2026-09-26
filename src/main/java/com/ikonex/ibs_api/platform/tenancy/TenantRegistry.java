package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class TenantRegistry {
    private final CompanyRepository companyRepository;

    private final Map<UUID, String> idToCode = new ConcurrentHashMap<>();
    private final Map<String, UUID> codeToId = new ConcurrentHashMap<>();

    public String getCode(UUID tenantId) {
        return idToCode.get(tenantId);
    }

    public UUID getId(String code) {
        return codeToId.get(code);
    }

    public void register(UUID tenantId, String code) {
        if (tenantId == null || code == null || code.isBlank()) {
            return;
        }
        idToCode.put(tenantId, code);
        codeToId.put(code, tenantId);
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
}
