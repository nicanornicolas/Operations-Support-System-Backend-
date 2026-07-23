package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.Subscriber;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SubscriberRepository extends JpaRepository<Subscriber, Long> {
    Optional<Subscriber> findByUserIdxno(Long userIdxno);
    List<Subscriber> findByUserIdxnoIn(Collection<Long> userIdxnos);
    Page<Subscriber> findAll(Pageable pageable);
    java.util.List<Subscriber> findByStationIdAndCompanyId(String stationId, String companyId);
    Page<Subscriber> findByStationIdAndCompanyId(String stationId, String companyId, Pageable pageable);
}
