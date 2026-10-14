package com.ikonex.ibs_api.network.infrastructure.repository;

import com.ikonex.ibs_api.network.infrastructure.entity.Station;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface StationRepository extends JpaRepository<Station, Long> {
    List<Station> findByLocationIdxno(Long locationIdxno);
    List<Station> findByLocation_CompanyId(String companyId);
}