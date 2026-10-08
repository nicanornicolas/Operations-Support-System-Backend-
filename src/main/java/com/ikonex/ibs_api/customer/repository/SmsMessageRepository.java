package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.SmsMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SmsMessageRepository extends JpaRepository<SmsMessage, Long> {
    List<SmsMessage> findByCustomerIdxnoAndCompanyIdOrderBySentAtDesc(Long customerIdxno, String companyId);

    java.util.Optional<SmsMessage> findFirstByCompanyIdAndDedupeKey(String companyId, String dedupeKey);
}