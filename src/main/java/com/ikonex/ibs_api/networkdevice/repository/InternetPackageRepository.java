package com.ikonex.ibs_api.networkdevice.repository;

import com.ikonex.ibs_api.networkdevice.entity.InternetPackage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface InternetPackageRepository extends JpaRepository<InternetPackage, Long> {

    List<InternetPackage> findByActiveTrue();

    List<InternetPackage> findByPackageTypeAndActiveTrue(String packageType);
}