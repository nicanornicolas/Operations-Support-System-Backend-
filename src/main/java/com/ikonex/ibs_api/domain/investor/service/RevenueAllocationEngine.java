package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.domain.investor.entity.RouterOwnershipHistory;
import com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class RevenueAllocationEngine {

    private final RouterOwnershipHistoryRepository ownershipRepository;

    public Optional<UUID> resolveInvestorForRouter(Long routerId, LocalDateTime targetDate) {
        if (routerId == null || targetDate == null) {
            return Optional.empty();
        }

        return ownershipRepository.findActiveOwnerAtDate(routerId, targetDate)
                .map(RouterOwnershipHistory::getInvestorId);
    }

    public Optional<RouterOwnershipHistory> getOwnershipRecord(Long routerId, LocalDateTime targetDate) {
        if (routerId == null || targetDate == null) {
            return Optional.empty();
        }

        return ownershipRepository.findActiveOwnerAtDate(routerId, targetDate);
    }
}
