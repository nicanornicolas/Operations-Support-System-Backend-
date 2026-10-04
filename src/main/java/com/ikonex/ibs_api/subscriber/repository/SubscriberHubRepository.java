package com.ikonex.ibs_api.subscriber.repository;

import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.util.List;

public interface SubscriberHubRepository {
    List<SubscriberHubRawRow> findRows(Pageable pageable, String statusFilter, String companyId, String search, LocalDate today);
    long countRows(String statusFilter, String companyId, String search, LocalDate today);
    SubscriberHubKpiRow kpis(String companyId, String search, LocalDate today);
    long countActiveSubscribers(String companyId, LocalDate today);
}
