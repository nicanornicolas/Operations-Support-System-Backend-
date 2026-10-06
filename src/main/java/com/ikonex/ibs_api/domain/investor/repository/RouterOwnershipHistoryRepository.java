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

    /**
     * The owner of a router at an instant. The end of a period is exclusive, so at the
     * instant a router changes hands it has exactly one owner (the new one).
     */
    @Query("SELECT r FROM RouterOwnershipHistory r WHERE r.routerId = :routerId AND " +
           "r.startDate <= :targetDate AND (r.endDate IS NULL OR :targetDate < r.endDate) " +
           "ORDER BY r.startDate DESC LIMIT 1")
    Optional<RouterOwnershipHistory> findActiveOwnerAtDate(@Param("routerId") Long routerId, @Param("targetDate") LocalDateTime targetDate);

    Optional<RouterOwnershipHistory> findByRouterIdAndEndDateIsNull(Long routerId);

    List<RouterOwnershipHistory> findByInvestorId(UUID investorId);

    List<RouterOwnershipHistory> findByAgreementIdAndEndDateIsNull(UUID agreementId);

    boolean existsByInvestorId(UUID investorId);
}
