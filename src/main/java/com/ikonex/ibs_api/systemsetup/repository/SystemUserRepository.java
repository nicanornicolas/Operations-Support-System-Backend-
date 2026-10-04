package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface SystemUserRepository extends JpaRepository<CustomerUser, Long> {
    List<CustomerUser> findByRole(String role);
    Optional<CustomerUser> findByUsername(String username);
    List<CustomerUser> findByStationIdAndCompanyId(String stationId, String companyId);
    List<CustomerUser> findByRoleAndCompanyId(String role, String companyId);
    List<CustomerUser> findByRoleAndStationIdAndCompanyId(String role, String stationId, String companyId);
}
