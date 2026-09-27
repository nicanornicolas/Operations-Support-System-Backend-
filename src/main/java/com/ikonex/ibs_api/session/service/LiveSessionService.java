package com.ikonex.ibs_api.session.service;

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
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@Service
@RequiredArgsConstructor
public class LiveSessionService {

    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final LiveSessionRepository liveSessionRepository;

    @Transactional(readOnly = true)
    public LiveSessionListResponse listLiveSessions(Pageable pageable, String companyId, String stationId) {
        String effectiveCompanyId = blankToNull(companyId);
        String effectiveStationId = blankToNull(stationId);
        List<LiveSessionRow> rows = liveSessionRepository.findLiveSessions(pageable, effectiveCompanyId, effectiveStationId);
        long total = liveSessionRepository.countLiveSessions(effectiveCompanyId, effectiveStationId);
        LiveSessionKpiRow kpis = liveSessionRepository.getLiveSessionKpis(effectiveCompanyId, effectiveStationId);
        Instant now = Instant.now();
        LocalDate today = LocalDate.now(EAT_ZONE);

        List<LiveSessionDTO> items = rows.stream()
                .map(row -> toDto(row, now, today))
                .toList();

        Page<LiveSessionDTO> page = new PageImpl<>(items, pageable, total);
        return LiveSessionListResponse.builder()
                .kpis(toKpis(kpis))
                .sessions(page)
                .build();
    }

    private LiveSessionDTO toDto(LiveSessionRow row, Instant now, LocalDate today) {
        Instant connectedAt = row.connectedAt() != null
                ? row.connectedAt().atZone(EAT_ZONE).toInstant()
                : null;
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
                .onlineDurationFormatted(LiveSessionFormatters.formatDuration(onlineDuration))
                .connectedAt(connectedAt)
                .expiryFormatted(LiveSessionFormatters.formatExpiry(expiryDate, today))
                .sessionId(row.sessionId())
                .phone(row.phone())
                .packageName(row.packageName())
                .voucherCode(row.voucherCode())
                .mpesaReceipt(row.mpesaReceipt())
                .amountPaid(row.amountPaid())
                .nasIp(row.nasIp())
                .online(row.online())
                .lastSeenAt(row.lastSeen() != null ? row.lastSeen().atZone(EAT_ZONE).toInstant() : null)
                .expiresAt(row.expiresAt() != null ? row.expiresAt().atZone(EAT_ZONE).toInstant() : null)
                .minutesRemaining(row.expiresAt() != null
                        ? Math.max(0L, Duration.between(now, row.expiresAt().atZone(EAT_ZONE).toInstant()).toMinutes())
                        : null)
                .build();
    }

    private LiveSessionKpisDTO toKpis(LiveSessionKpiRow kpis) {
        return LiveSessionKpisDTO.builder()
                .currentlyConnected(kpis != null ? kpis.currentlyConnected() : 0L)
                .pppoeCount(kpis != null ? kpis.pppoeCount() : 0L)
                .hotspotCount(kpis != null ? kpis.hotspotCount() : 0L)
                .paidNotConnected(kpis != null ? kpis.paidNotConnected() : 0L)
                .lostContact(kpis != null ? kpis.lostContact() : 0L)
                .downloadBytesTotal(kpis != null ? kpis.downloadBytesTotal() : "0")
                .uploadBytesTotal(kpis != null ? kpis.uploadBytesTotal() : "0")
                .totalBytesTotal(kpis != null ? kpis.totalBytesTotal() : "0")
                .build();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
