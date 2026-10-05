package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.PppoePackage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PppoePackageRepository extends JpaRepository<PppoePackage, UUID> {
    Optional<PppoePackage> findByName(String name);

    Optional<PppoePackage> findByNameAndTenantId(String name, UUID tenantId);

    java.util.List<PppoePackage> findByTenantId(UUID tenantId);
}
