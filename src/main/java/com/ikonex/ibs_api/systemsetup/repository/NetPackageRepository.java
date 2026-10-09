package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface NetPackageRepository extends JpaRepository<NetPackage, Long>, JpaSpecificationExecutor<NetPackage> {

    List<NetPackage> findByActiveStatusTrue();

    List<NetPackage> findByCompanyId(String companyId);

    List<NetPackage> findByPackageCategory(String packageCategory);

    List<NetPackage> findByPackageCategoryAndActiveStatusTrue(String packageCategory);

    boolean existsByPackageNameIgnoreCase(String packageName);

    Optional<NetPackage> findByPackageNameIgnoreCase(String packageName);

    boolean existsByCompanyIdAndPackageNameIgnoreCase(String companyId, String packageName);

    Optional<NetPackage> findByCompanyIdAndPackageNameIgnoreCase(String companyId, String packageName);

    List<NetPackage> findByActiveStatusTrueAndIsApprovedTrue();

    List<NetPackage> findByPackageCategoryAndActiveStatusTrueAndIsApprovedTrue(String packageCategory);

    /**
     * TV catalog for one tenant: TV category or service type, active, approved, and
     * owned by the company or unscoped (legacy shared package, company_id NULL).
     */
    @Query("""
            SELECT p FROM NetPackage p
            WHERE (UPPER(p.packageCategory) = 'TV' OR UPPER(p.serviceType) = 'TV')
              AND p.activeStatus = TRUE
              AND p.isApproved = TRUE
              AND (p.companyId IS NULL OR TRIM(p.companyId) = '' OR UPPER(p.companyId) = UPPER(:companyCode))
            ORDER BY p.price ASC, p.idxno ASC
            """)
    List<NetPackage> findPurchasableTvPackages(@Param("companyCode") String companyCode);
}
