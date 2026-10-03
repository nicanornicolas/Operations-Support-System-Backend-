package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

import java.util.Optional;

public interface UsersRepository extends JpaRepository<CustomerUser, Long>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<CustomerUser> {

    @Query("SELECT u FROM CustomerUser u WHERE u.role != :roleCode")
    List<CustomerUser> findAllExcludingRoleCode(@Param("roleCode") String roleCode);

    @Query("SELECT u FROM CustomerUser u WHERE u.role != :roleCode AND u.stationId = :stationId AND u.companyId = :companyId")
    List<CustomerUser> findAllExcludingRoleCodeAndStationIdAndCompanyId(@Param("roleCode") String roleCode, @Param("stationId") String stationId, @Param("companyId") String companyId);

    List<CustomerUser> findByStationIdAndCompanyId(String stationId, String companyId);

    @Query("SELECT u FROM CustomerUser u WHERE u.role != :roleCode AND u.companyId = :companyId")
    List<CustomerUser> findAllExcludingRoleCodeAndCompanyId(@Param("roleCode") String roleCode, @Param("companyId") String companyId);

    Optional<CustomerUser> findByUsername(String username);
    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
    boolean existsByPhoneNumber(String phoneNumber);
}
