package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.entity.SystemUser;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface SystemUserRepository extends JpaRepository<SystemUser, Long> {
    List<SystemUser> findByRole(String role);
}