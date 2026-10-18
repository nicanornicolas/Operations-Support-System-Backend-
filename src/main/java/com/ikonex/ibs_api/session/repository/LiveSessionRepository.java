package com.ikonex.ibs_api.session.repository;

import org.springframework.data.domain.Pageable;

import java.util.List;

public interface LiveSessionRepository {
    List<LiveSessionRow> findLiveSessions(Pageable pageable, String companyId, String stationId);
    long countLiveSessions(String companyId, String stationId);
    LiveSessionKpiRow getLiveSessionKpis(String companyId, String stationId);

    /**
     * One page of rows, the total and the KPIs from a single statement: the live-session query
     * runs once instead of three times, and all three come from the same snapshot.
     */
    LivePage findLivePage(Pageable pageable, String companyId, String stationId);

    record LivePage(List<LiveSessionRow> rows, long total, LiveSessionKpiRow kpis) {
    }

    /** Sessions online now on one router, split by service (TV is in the total only). */
    record RouterOnline(long total, long pppoe, long hotspot) {
    }

    /** Online sessions keyed by network_device.id; routers with none are absent. Null company = all. */
    java.util.Map<Long, RouterOnline> onlineByRouter(String companyId);
}
