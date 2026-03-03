package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.Subscriber;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SubscriberRepository extends JpaRepository<Subscriber, Long> {
    Optional<Subscriber> findByUserIdxno(Long userIdxno);
    Page<Subscriber> findAll(Pageable pageable);
}
