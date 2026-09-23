package com.ikonex.ibs_api.network.infrastructure.repository;

import com.ikonex.ibs_api.network.infrastructure.entity.Region;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;

@Repository
public interface RegionRepository extends JpaRepository<Region, Long> {
    Optional<Region> findByRegionCode(String regionCode);
    boolean existsByRegionCode(String regionCode);
    @Query("SELECT DISTINCT r FROM Region r LEFT JOIN FETCH r.locations WHERE r.isActive = true")
    List<Region> findAllActiveWithChildNodes();
}