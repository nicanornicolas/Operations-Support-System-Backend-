package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface NetPackageRepository extends JpaRepository<NetPackage, Long> {

    List<NetPackage> findByActiveStatusTrue();

    List<NetPackage> findByPackageCategory(String packageCategory);

    boolean existsByPackageNameIgnoreCase(String packageName);

    java.util.Optional<NetPackage> findByPackageNameIgnoreCase(String packageName);
}