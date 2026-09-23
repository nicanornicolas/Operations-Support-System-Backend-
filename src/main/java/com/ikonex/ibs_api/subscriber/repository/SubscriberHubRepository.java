package com.ikonex.ibs_api.subscriber.repository;

import org.springframework.data.domain.Pageable;

import java.util.List;

public interface SubscriberHubRepository {
    List<SubscriberHubRawRow> findRows(Pageable pageable, String statusFilter, String companyId, String search);
    long countRows(String statusFilter, String companyId, String search);
}
