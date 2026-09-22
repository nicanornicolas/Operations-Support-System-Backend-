package com.ikonex.ibs_api.session.repository;

import org.springframework.data.domain.Pageable;

import java.util.List;

public interface LiveSessionRepository {
    List<LiveSessionRow> findLiveSessions(Pageable pageable, String companyId, String stationId);
    long countLiveSessions(String companyId, String stationId);
    LiveSessionKpiRow getLiveSessionKpis(String companyId, String stationId);
}
