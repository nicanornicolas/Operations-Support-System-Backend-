package com.ikonex.ibs_api.subscriber.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.subscriber.dto.SubscriberHubKpis;
import com.ikonex.ibs_api.subscriber.dto.SubscriberHubResponse;
import com.ikonex.ibs_api.subscriber.dto.SubscriberHubRow;
import com.ikonex.ibs_api.subscriber.repository.SubscriberHubRawRow;
import com.ikonex.ibs_api.subscriber.repository.SubscriberHubRepository;
import com.ikonex.ibs_api.subscriber.util.SubscriberHubStatusUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class SubscriberHubService {

    private final SubscriberHubRepository repository;

    @Transactional(readOnly = true)
    public SubscriberHubResponse getHub(Pageable pageable, String statusFilter, String companyId, String search) {
        LocalDate today = BusinessTime.nowEat().toLocalDate();
        List<SubscriberHubRawRow> rawRows = repository.findRows(pageable, blank(statusFilter), blank(companyId), blank(search));
        List<SubscriberHubRow> rows = rawRows.stream()
                .map(row -> mapRow(row, today))
                .filter(row -> statusFilter == null || statusFilter.isBlank() || row.getStatus().equalsIgnoreCase(statusFilter))
                .toList();
        long total = repository.countRows(blank(statusFilter), blank(companyId), blank(search));
        return SubscriberHubResponse.builder()
                .kpis(kpis(rows, rawRows, today))
                .rows(new PageImpl<>(rows, pageable, total))
                .build();
    }

    private SubscriberHubRow mapRow(SubscriberHubRawRow raw, LocalDate today) {
        String status = SubscriberHubStatusUtil.deriveStatus(raw.userActive(), raw.accountStatus(),
                raw.subscriptionStatus(), raw.expiryDate(), raw.unpaidBalance(), today);
        return SubscriberHubRow.builder()
                .id(raw.id())
                .code(raw.code())
                .fullName(raw.fullName())
                .phone(raw.phone())
                .email(raw.email())
                .type(type(raw))
                .planName(raw.pppoePackageName())
                .planSpeed(raw.downloadSpeed() != null ? raw.downloadSpeed() + " Mbps" : null)
                .planPrice(raw.pppoePrice())
                .expiryText(SubscriberHubStatusUtil.expiryText(raw.expiryDate(), today))
                .expiryDate(raw.expiryDate())
                .isExpiringToday(SubscriberHubStatusUtil.isExpiringToday(raw.expiryDate(), today))
                .status(status)
                .nasName(raw.nasName())
                .deviceType(raw.deviceType())
                .macAddress(raw.macAddress())
                .ipAddress(raw.ipAddress())
                .build();
    }

    private String type(SubscriberHubRawRow raw) {
        if ("TV".equalsIgnoreCase(raw.customerDeviceServiceType()) && "TV".equalsIgnoreCase(raw.tvPackageCategory())) {
            return "TV_BUNDLED";
        }
        if ("ACTIVE".equalsIgnoreCase(raw.hotspotSessionStatus()) || "HOTSPOT".equalsIgnoreCase(raw.customerDeviceServiceType())) {
            return "HOTSPOT";
        }
        return "PPPOE";
    }

    private SubscriberHubKpis kpis(List<SubscriberHubRow> rows, List<SubscriberHubRawRow> rawRows, LocalDate today) {
        long online = rows.stream().filter(r -> r.getIpAddress() != null && !r.getIpAddress().isBlank()).count();
        long atRisk = rows.stream().filter(r -> "GRACE".equals(r.getStatus())).count();
        LocalDate weekStart = today.minusDays(6);
        long newThisWeek = rawRows.stream()
                .filter(r -> r.createdAt() != null)
                .filter(r -> {
                    LocalDate created = r.createdAt().toLocalDate();
                    return !created.isBefore(weekStart) && !created.isAfter(today);
                })
                .count();
        return SubscriberHubKpis.builder()
                .allUsersCount(rows.size())
                .expiringIn7DaysCount(rows.stream().filter(r -> SubscriberHubStatusUtil.isExpiringIn7Days(r.getExpiryDate(), today)).count())
                .newThisWeekCount(newThisWeek)
                .onlineCount(online)
                .onlinePercentage(rows.isEmpty() ? 0.0 : Math.round((online * 1000.0 / rows.size())) / 10.0)
                .atRiskCount(atRisk)
                .build();
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
