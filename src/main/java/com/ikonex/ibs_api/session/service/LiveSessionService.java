package com.ikonex.ibs_api.session.service;

import com.ikonex.ibs_api.session.dto.LiveSessionDTO;
import com.ikonex.ibs_api.session.dto.LiveSessionKpisDTO;
import com.ikonex.ibs_api.session.dto.LiveSessionListResponse;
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
        List<LiveSessionRow> rows = liveSessionRepository.findLiveSessions(pageable, blankToNull(companyId), blankToNull(stationId));
        long total = liveSessionRepository.countLiveSessions(blankToNull(companyId), blankToNull(stationId));
        Instant now = Instant.now();
        LocalDate today = LocalDate.now(EAT_ZONE);

        List<LiveSessionDTO> items = rows.stream()
                .map(row -> toDto(row, now, today))
                .toList();

        Page<LiveSessionDTO> page = new PageImpl<>(items, pageable, total);
        return LiveSessionListResponse.builder()
                .kpis(toKpis(items))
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
                .build();
    }

    private LiveSessionKpisDTO toKpis(List<LiveSessionDTO> items) {
        long pppoeCount = items.stream().filter(i -> "PPPoE".equals(i.getProtocol())).count();
        long hotspotCount = items.stream().filter(i -> "Hotspot".equals(i.getProtocol())).count();
        long downloadTotal = items.stream().mapToLong(i -> safe(i.getDownloadBytes())).sum();
        long uploadTotal = items.stream().mapToLong(i -> safe(i.getUploadBytes())).sum();
        return LiveSessionKpisDTO.builder()
                .currentlyConnected(items.size())
                .pppoeCount(pppoeCount)
                .hotspotCount(hotspotCount)
                .downloadBytesTotal(downloadTotal)
                .uploadBytesTotal(uploadTotal)
                .totalBytesTotal(downloadTotal + uploadTotal)
                .build();
    }

    private static long safe(Long value) {
        return value != null ? value : 0L;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
