package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.entity.SystemUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

import java.util.Optional;

public interface UsersRepository extends JpaRepository<SystemUser, Long> {

    @Query("SELECT u FROM SystemUser u WHERE u.role != :roleCode")
    List<SystemUser> findAllExcludingRoleCode(@Param("roleCode") String roleCode);

    @Query("SELECT u FROM SystemUser u WHERE u.role != :roleCode AND u.stationId = :stationId AND u.companyId = :companyId")
    List<SystemUser> findAllExcludingRoleCodeAndStationIdAndCompanyId(@Param("roleCode") String roleCode, @Param("stationId") String stationId, @Param("companyId") String companyId);

    List<SystemUser> findByStationIdAndCompanyId(String stationId, String companyId);

    Optional<SystemUser> findByUsername(String username);
    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
    boolean existsByPhoneNumber(String phoneNumber);
}

/*
package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.entity.SystemUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface UsersRepository extends JpaRepository<SystemUser, Long> {

    @Query("SELECT u FROM SystemUser u WHERE u.role != :roleCode")
    List<SystemUser> findAllExcludingRoleCode(@Param("roleCode") String roleCode);
}

*/