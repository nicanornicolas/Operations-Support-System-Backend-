package com.ikonex.ibs_api.domain.investor.repository;

import com.ikonex.ibs_api.domain.investor.entity.RouterOwnershipHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface RouterOwnershipHistoryRepository extends JpaRepository<RouterOwnershipHistory, UUID> {

    @Query("SELECT r FROM RouterOwnershipHistory r WHERE r.routerId = :routerId AND " +
           "(:targetDate >= r.startDate AND (:targetDate <= r.endDate OR r.endDate IS NULL)) " +
           "ORDER BY r.startDate DESC")
    Optional<RouterOwnershipHistory> findActiveOwnerAtDate(@Param("routerId") Long routerId, @Param("targetDate") LocalDateTime targetDate);

    List<RouterOwnershipHistory> findByInvestorId(UUID investorId);

    boolean existsByInvestorId(UUID investorId);
}
