package com.ikonex.ibs_api.networkdevice.repository;

import com.ikonex.ibs_api.networkdevice.entity.VoucherIdempotencyKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface VoucherIdempotencyKeyRepository extends JpaRepository<VoucherIdempotencyKey, Long> {

    Optional<VoucherIdempotencyKey> findByCompanyIdAndEndpointAndIdempotencyKey(
            String companyId, String endpoint, String idempotencyKey);
}
