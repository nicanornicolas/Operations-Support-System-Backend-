package com.ikonex.ibs_api.session.service;

import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.session.dto.LiveSessionDTO;
import com.ikonex.ibs_api.session.dto.LiveSessionKpisDTO;
import com.ikonex.ibs_api.session.dto.LiveSessionListResponse;
import com.ikonex.ibs_api.session.repository.LiveSessionKpiRow;
import com.ikonex.ibs_api.session.repository.LiveSessionRepository;
import com.ikonex.ibs_api.session.repository.LiveSessionRow;
import com.ikonex.ibs_api.session.util.LiveSessionFormatters;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class LiveSessionService {

    /** Largest page a client may request; larger sizes are clamped, not rejected. */
    public static final int MAX_PAGE_SIZE = 200;
    /** Suggested client polling interval; RADIUS interim updates arrive every ~5 min. */
    public static final int REFRESH_INTERVAL_SECONDS = 30;

    private final LiveSessionRepository liveSessionRepository;
    private final ScopedQueryService scopedQueryService;

    // REPEATABLE READ: rows, count and KPIs come from one snapshot, so
    // sessions.totalElements = currentlyConnected + paidNotConnected + lostContact + offline.
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public LiveSessionListResponse listLiveSessions(Pageable pageable, String companyId, String stationId) {
        // Tenant boundary: a non-SYSADMIN caller is always pinned to their own
        // company (a different requested company is a 403); SYSADMIN may choose.
        String effectiveCompanyId = scopedQueryService.resolveRequestedCompanyScope(blankToNull(companyId));
        String effectiveStationId = blankToNull(stationId);
        Pageable page = clamp(pageable);

        List<LiveSessionRow> rows = liveSessionRepository.findLiveSessions(page, effectiveCompanyId, effectiveStationId);
        long total = liveSessionRepository.countLiveSessions(effectiveCompanyId, effectiveStationId);
        LiveSessionKpiRow kpis = liveSessionRepository.getLiveSessionKpis(effectiveCompanyId, effectiveStationId);
        Instant now = Instant.now();
        LocalDate today = BusinessTime.nowEat().toLocalDate();

        List<LiveSessionDTO> items = rows.stream()
                .map(row -> toDto(row, now, today))
                .toList();

        Page<LiveSessionDTO> sessions = new PageImpl<>(items, page, total);
        return LiveSessionListResponse.builder()
                .kpis(toKpis(kpis))
                .sessions(sessions)
                .scope(LiveSessionListResponse.Scope.builder()
                        .companyId(effectiveCompanyId)
                        .stationId(effectiveStationId)
                        .page(page.getPageNumber())
                        .size(page.getPageSize())
                        .build())
                .generatedAt(now)
                .refreshIntervalSeconds(REFRESH_INTERVAL_SECONDS)
                .build();
    }

    static Pageable clamp(Pageable pageable) {
        if (pageable == null || pageable.isUnpaged()) {
            return PageRequest.of(0, 50);
        }
        int size = Math.max(1, Math.min(pageable.getPageSize(), MAX_PAGE_SIZE));
        return PageRequest.of(Math.max(0, pageable.getPageNumber()), size);
    }

    private LiveSessionDTO toDto(LiveSessionRow row, Instant now, LocalDate today) {
        Instant connectedAt = ApiTime.fromEat(row.connectedAt());
        Duration onlineDuration = connectedAt != null ? Duration.between(connectedAt, now) : Duration.ZERO;
        LocalDate expiryDate = row.expiryDate() != null
                ? row.expiryDate()
                : row.expiresAt() != null ? row.expiresAt().toLocalDate() : null;

        return LiveSessionDTO.builder()
                .subscriberCode(row.subscriberCode())
                .subscriberName(row.subscriberName())
                .protocol(row.protocol())
                .deviceMac(row.deviceMac())
                .assignedIp(row.assignedIp())
                .routerName(row.routerName())
                .routerManagementIp(row.routerManagementIp())
                .downloadBytes(row.downloadBytes())
                .uploadBytes(row.uploadBytes())
                .countersAvailable(row.downloadBytes() != null && row.uploadBytes() != null)
                .onlineDurationFormatted(LiveSessionFormatters.formatDuration(onlineDuration))
                .connectedAt(connectedAt)
                .expiryDate(expiryDate)
                .expiresAt(ApiTime.fromEat(row.expiresAt()))
                .expiryFormatted(LiveSessionFormatters.formatExpiry(expiryDate, today))
                .sessionId(row.sessionId())
                .phone(row.phone())
                .packageName(row.packageName())
                .voucherCode(row.voucherCode())
                .mpesaReceipt(row.mpesaReceipt())
                .amountPaid(row.amountPaid())
                .nasIp(row.nasIp())
                .online(row.online())
                .lastSeenAt(ApiTime.fromEat(row.lastSeen()))
                .offlineSince(ApiTime.fromEat(row.offlineSince()))
                .connectionState(row.online() ? "ONLINE"
                        : row.lastSeen() != null ? "LOST_CONTACT"
                        : row.offlineSince() != null ? "OFFLINE" : "PAID_NOT_CONNECTED")
                .minutesRemaining(row.expiresAt() != null
                        ? Math.max(0L, Duration.between(now, ApiTime.fromEat(row.expiresAt())).toMinutes())
                        : null)
                .build();
    }

    private LiveSessionKpisDTO toKpis(LiveSessionKpiRow kpis) {
        return LiveSessionKpisDTO.builder()
                .currentlyConnected(kpis != null ? kpis.currentlyConnected() : 0L)
                .pppoeCount(kpis != null ? kpis.pppoeCount() : 0L)
                .hotspotCount(kpis != null ? kpis.hotspotCount() : 0L)
                .tvCount(kpis != null ? kpis.tvCount() : 0L)
                .paidNotConnected(kpis != null ? kpis.paidNotConnected() : 0L)
                .lostContact(kpis != null ? kpis.lostContact() : 0L)
                .offline(kpis != null ? kpis.offline() : 0L)
                .sessionsWithoutCounters(kpis != null ? kpis.sessionsWithoutCounters() : 0L)
                .downloadBytesTotal(kpis != null ? kpis.downloadBytesTotal() : "0")
                .uploadBytesTotal(kpis != null ? kpis.uploadBytesTotal() : "0")
                .totalBytesTotal(kpis != null ? kpis.totalBytesTotal() : "0")
                .build();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
