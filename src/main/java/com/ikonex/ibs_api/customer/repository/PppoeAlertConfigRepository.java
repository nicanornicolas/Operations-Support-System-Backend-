package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.PppoeAlertConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PppoeAlertConfigRepository extends JpaRepository<PppoeAlertConfig, UUID> {
    Optional<PppoeAlertConfig> findByCustomerId(UUID customerId);
}
