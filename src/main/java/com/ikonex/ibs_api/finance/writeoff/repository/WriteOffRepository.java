package com.ikonex.ibs_api.finance.writeoff.repository;

import com.ikonex.ibs_api.finance.writeoff.entity.WriteOff;
import com.ikonex.ibs_api.finance.writeoff.enums.WriteOffStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public interface WriteOffRepository extends JpaRepository<WriteOff, UUID>, JpaSpecificationExecutor<WriteOff> {
    List<WriteOff> findByCustomerIdAndStatusAndCreatedAtBetween(UUID customerId, WriteOffStatus status, LocalDateTime start, LocalDateTime end);
}
