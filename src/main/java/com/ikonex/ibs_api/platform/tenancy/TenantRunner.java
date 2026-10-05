package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Runs background work for one company at a time (blueprint 13.8). Each transaction opened
 * inside the callback belongs to that company; the previous binding is restored afterwards.
 * Open transactions INSIDE the callback: a transaction that is already running holds its
 * connection and keeps the company it started with. In a web request the same is true from
 * the request's first query onwards; {@link TenantSwitchGuard} refuses a switch made later.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantRunner {

    private final CompanyRepository companyRepository;
    private final TenantRegistry tenantRegistry;

    public UUID tenantIdOf(String companyCode) {
        return tenantRegistry.getId(companyCode);
    }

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

    /**
     * Hands each record to {@code work} under the binding of the company that owns it. For
     * jobs whose query is not filtered by company: the records are read once (platform
     * scope) and every record is still handled exactly once. A record without a known
     * company is skipped and logged, never handled under another company. One company
     * failing is logged and does not stop the others.
     */
    public <T> void forEachByCompany(String actor, Collection<T> records, Function<T, String> companyCode,
                                     Consumer<T> work) {
        forEachByTenantId(actor, records, record -> tenantRegistry.getId(companyCode.apply(record)), work);
    }

    /** {@link #forEachByCompany} for records that carry the company id instead of its code. */
    public <T> void forEachByTenantId(String actor, Collection<T> records, Function<T, UUID> tenantId,
                                      Consumer<T> work) {
        forEachCompanyBatch(actor, records, tenantId, owned -> owned.forEach(work));
    }

    /** {@link #forEachByTenantId} for work that takes all of one company's records at once. */
    public <T> void forEachCompanyBatch(String actor, Collection<T> records, Function<T, UUID> tenantId,
                                        Consumer<List<T>> work) {
        Map<UUID, List<T>> byTenant = new LinkedHashMap<>();
        int skipped = 0;
        for (T record : records) {
            UUID id = tenantId.apply(record);
            if (id == null) {
                skipped++;
                continue;
            }
            byTenant.computeIfAbsent(id, key -> new ArrayList<>()).add(record);
        }
        if (skipped > 0) {
            log.error("[{}] skipped {} record(s) that belong to no known company", actor, skipped);
        }
        byTenant.forEach((id, owned) -> {
            try {
                runForTenant(id, actor, () -> work.accept(owned));
            } catch (RuntimeException ex) {
                log.error("[{}] failed for company {}: {}", actor, tenantRegistry.getCode(id), ex.getMessage(), ex);
            }
        });
    }

    private static <T> T with(Binding binding, Supplier<T> work) {
        // on a web thread whose connection is already taken, a switch would silently not happen
        TenantSwitchGuard.beforeSwitch(binding);
        Binding previous = TenantContext.current().orElse(null);
        TenantContext.bind(binding);
        try {
            return work.get();
        } finally {
            TenantContext.bind(previous);
        }
    }
}
