package com.ikonex.ibs_api.session.repository;

import org.springframework.data.domain.Pageable;

import java.util.List;

public interface LiveSessionRepository {
    List<LiveSessionRow> findLiveSessions(Pageable pageable, String companyId, String stationId);
    long countLiveSessions(String companyId, String stationId);
    LiveSessionKpiRow getLiveSessionKpis(String companyId, String stationId);

    /** Sessions online now on one router, split by service (TV is in the total only). */
    record RouterOnline(long total, long pppoe, long hotspot) {
    }

    /** Online sessions keyed by network_device.id; routers with none are absent. Null company = all. */
    java.util.Map<Long, RouterOnline> onlineByRouter(String companyId);
}
