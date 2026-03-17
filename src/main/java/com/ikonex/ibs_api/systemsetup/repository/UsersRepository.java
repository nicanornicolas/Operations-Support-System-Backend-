package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.entity.SystemUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface UsersRepository extends JpaRepository<SystemUser, Long> {

    // Get all users whose role code is NOT the specified one
    @Query("SELECT u FROM SystemUser u WHERE u.role != :roleCode")
    List<SystemUser> findAllExcludingRoleCode(@Param("roleCode") String roleCode);
}