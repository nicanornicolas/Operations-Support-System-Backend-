package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Runs background work for one company at a time (blueprint 13.8). Each transaction opened
 * inside the callback belongs to that company; the previous binding is restored afterwards.
 * Open transactions INSIDE the callback: a transaction that is already running holds its
 * connection and keeps the company it started with.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantRunner {

    private final CompanyRepository companyRepository;

    public <T> T callForTenant(UUID tenantId, String actor, Supplier<T> work) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId is required");
        }
        return with(new Binding(tenantId, Scope.TENANT, actor, null, null), work);
    }

    public void runForTenant(UUID tenantId, String actor, Runnable work) {
        callForTenant(tenantId, actor, () -> {
            work.run();
            return null;
        });
    }

    /** Cross-company work that has no single owner (platform reports, housekeeping). */
    public <T> T callAsPlatform(String actor, Supplier<T> work) {
        return with(new Binding(null, Scope.PLATFORM, actor, null, null), work);
    }

    /**
     * Runs {@code work} once per active company. One company failing is logged and does
     * not stop the others.
     */
    public void forEachTenant(String actor, Consumer<Company> work) {
        for (Company company : callAsPlatform(actor, companyRepository::findAll)) {
            if (Boolean.FALSE.equals(company.getIsActive())) {
                continue;
            }
            try {
                runForTenant(company.getId(), actor, () -> work.accept(company));
            } catch (RuntimeException ex) {
                log.error("[{}] failed for company {}: {}", actor, company.getCode(), ex.getMessage(), ex);
            }
        }
    }

    private static <T> T with(Binding binding, Supplier<T> work) {
        Binding previous = TenantContext.current().orElse(null);
        TenantContext.bind(binding);
        try {
            return work.get();
        } finally {
            TenantContext.bind(previous);
        }
    }
}
