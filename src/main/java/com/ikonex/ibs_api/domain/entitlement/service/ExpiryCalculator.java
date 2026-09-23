package com.ikonex.ibs_api.domain.entitlement.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExpiryCalculator {

    private final NetPackageRepository netPackageRepository;
    private final PppoePackageRepository pppoePackageRepository;

    public LocalDateTime calculateHotspotExpiry(Long packageId) {
        return calculateHotspotExpiryFrom(packageId, BusinessTime.nowEat());
    }

    public LocalDateTime calculateHotspotExpiryFrom(Long packageId, LocalDateTime base) {
        if (packageId == null) return base.plusHours(24);

        return netPackageRepository.findById(packageId)
                .map(pkg -> {
                    Integer validityValue = pkg.getValidityValue();
                    if (validityValue == null) {
                        log.warn("NetPackage validityValue is null, defaulting to 1 day");
                        return base.plusDays(1);
                    }
                    if ("HOURS".equalsIgnoreCase(pkg.getValidityType())) {
                        return base.plusHours(validityValue);
                    } else if ("DAYS".equalsIgnoreCase(pkg.getValidityType())) {
                        return base.plusDays(validityValue);
                    } else {
                        log.warn("Unknown validityType: {}, defaulting to days", pkg.getValidityType());
                        return base.plusDays(validityValue);
                    }
                })
                .orElse(base.plusHours(24));
    }

    public LocalDateTime calculatePppoeExpiry(java.util.UUID pppoePackageId) {
        LocalDateTime now = BusinessTime.nowEat();
        if (pppoePackageId == null) return now.plusDays(30);
        
        return pppoePackageRepository.findById(pppoePackageId)
                .map(pkg -> pkg.getDurationDays() != null && pkg.getDurationDays() > 0 
                        ? now.plusDays(pkg.getDurationDays()) : now.plusDays(30))
                .orElse(now.plusDays(30));
    }
}
