package com.ikonex.ibs_api.bulkalerts.core.repository;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertOptout;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BulkAlertOptoutRepository extends JpaRepository<BulkAlertOptout, Long> {

    boolean existsByTenantIdAndChannelAndRecipient(String tenantId, AlertChannel channel, String recipient);

    Optional<BulkAlertOptout> findByTenantIdAndChannelAndRecipient(String tenantId, AlertChannel channel, String recipient);

    List<BulkAlertOptout> findByTenantIdOrderByOptedOutAtDesc(String tenantId);
}
