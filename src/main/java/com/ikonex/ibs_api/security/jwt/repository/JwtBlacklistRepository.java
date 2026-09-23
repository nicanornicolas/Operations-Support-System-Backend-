package com.ikonex.ibs_api.security.jwt.repository;

import com.ikonex.ibs_api.security.jwt.entity.JwtBlacklist;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.UUID;

@Repository
public interface JwtBlacklistRepository extends JpaRepository<JwtBlacklist, UUID> {
    boolean existsByToken(String token);
    void deleteByExpiresAtBefore(LocalDateTime cutoffTime);
}
