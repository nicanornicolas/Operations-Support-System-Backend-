package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NetPackageServiceSellableTest {

    private static NetPackage pkg(long id, String name, String category, String serviceType, String price) {
        NetPackage pkg = new NetPackage();
        pkg.setIdxno(id);
        pkg.setPackageName(name);
        pkg.setPackageCategory(category);
        pkg.setServiceType(serviceType);
        pkg.setPrice(new BigDecimal(price));
        pkg.setActiveStatus(true);
        pkg.setIsApproved(true);
        return pkg;
    }

    @Test
    @SuppressWarnings("unchecked")
    void hotspotPackagesAreListedWhateverTheirDurationCategory() {
        NetPackageRepository repository = mock(NetPackageRepository.class);
        ScopedQueryService scope = mock(ScopedQueryService.class);
        when(scope.getCurrentUser()).thenReturn(UserPrincipal.builder().username("admin").role("01").companyScope("CMP-ADR-001").build());
        when(scope.resolveEffectiveCompanyScope(null)).thenReturn("CMP-ADR-001");
        when(repository.findAll(any(Specification.class))).thenReturn(List.of(
                pkg(1, "Monthly Hispeed", "Monthly", "HOTSPOT", "1500"),
                pkg(2, "24 Hours Basic", "Daily", "HOTSPOT", "50"),
                pkg(3, "Legacy", "HOTSPOT", null, "20"),
                pkg(4, "TV Monthly", "Monthly", "TV", "300")));
        NetPackageService service = new NetPackageService(repository, scope, mock(CompanyAssignment.class));

        List<NetPackageResponse> sellable = service.getSellable(NetPackageGuard.Product.HOTSPOT);

        assertEquals(List.of("Legacy", "24 Hours Basic", "Monthly Hispeed"),
                sellable.stream().map(NetPackageResponse::getPackageName).toList());
    }
}
