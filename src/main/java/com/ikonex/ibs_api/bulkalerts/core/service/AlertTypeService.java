package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertType;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertTypeRepository;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertTenantProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Read access to trigger types and the placeholders each allows. */
@Service
@RequiredArgsConstructor
public class AlertTypeService {

    /** Available in every template; values come from the tenant profile. */
    public static final List<String> COMMON_PLACEHOLDERS = List.of("tenantName", "supportPhone", "supportEmail");

    private final BulkAlertTypeRepository types;
    private final AlertTenantProvider tenants;

    public List<BulkAlertType> listActive() {
        return types.findAllByActiveTrueOrderByModuleAscCodeAsc();
    }

    public Optional<BulkAlertType> find(String code) {
        return code == null ? Optional.empty() : types.findByCode(code.trim().toUpperCase());
    }

    public BulkAlertType require(String code) {
        BulkAlertType type = find(code).orElseThrow(() -> BulkAlertException.badRequest("Unknown alert type: " + code));
        if (!type.isActive()) {
            throw BulkAlertException.badRequest("Alert type " + type.getCode() + " is disabled.");
        }
        return type;
    }

    /** Type placeholders + common ones + host-wide extras (IBS: companyName). */
    public Set<String> allowedPlaceholders(BulkAlertType type) {
        Set<String> allowed = new LinkedHashSet<>(type.getPlaceholders());
        allowed.addAll(COMMON_PLACEHOLDERS);
        allowed.addAll(tenants.profile(null).variables().keySet());
        return allowed;
    }
}
