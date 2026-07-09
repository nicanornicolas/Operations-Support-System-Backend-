package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.entity.SystemUser;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface SystemUserRepository extends JpaRepository<SystemUser, Long> {
    List<SystemUser> findByRole(String role);
    Optional<SystemUser> findByUsername(String username);
    List<SystemUser> findByStationIdAndCompanyId(String stationId, String companyId);
    List<SystemUser> findByRoleAndStationIdAndCompanyId(String role, String stationId, String companyId);
}
