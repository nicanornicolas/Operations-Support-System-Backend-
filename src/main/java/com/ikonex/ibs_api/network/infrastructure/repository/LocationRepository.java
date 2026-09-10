package com.ikonex.ibs_api.network.infrastructure.repository;

import com.ikonex.ibs_api.network.infrastructure.entity.Location;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface LocationRepository extends JpaRepository<Location, Long> {
    List<Location> findByRegionIdxno(Long regionIdxno);
    List<Location> findByRegionIdxnoAndCompanyId(Long regionIdxno, String companyId);
    List<Location> findByCompanyId(String companyId);
}