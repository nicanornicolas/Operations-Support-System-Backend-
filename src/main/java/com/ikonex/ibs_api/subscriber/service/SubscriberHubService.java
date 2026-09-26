package com.ikonex.ibs_api.subscriber.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.subscriber.dto.SubscriberHubKpis;
import com.ikonex.ibs_api.subscriber.dto.SubscriberHubResponse;
import com.ikonex.ibs_api.subscriber.dto.SubscriberHubRow;
import com.ikonex.ibs_api.subscriber.repository.SubscriberHubKpiRow;
import com.ikonex.ibs_api.subscriber.repository.SubscriberHubRawRow;
import com.ikonex.ibs_api.subscriber.repository.SubscriberHubRepository;
import com.ikonex.ibs_api.subscriber.util.SubscriberHubStatusUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class SubscriberHubService {

    public static final int MAX_PAGE_SIZE = 200;
    public static final String KPI_SCOPE = "KPIS_IGNORE_STATUS_FILTER_AND_PAGINATION";
    private static final Set<String> STATUSES = Set.of("ACTIVE", "GRACE", "EXPIRED", "SUSPENDED");

    private final SubscriberHubRepository repository;
    private final ScopedQueryService scopedQueryService;

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public SubscriberHubResponse getHub(Pageable pageable, String statusFilter, String companyId, String search) {
        LocalDate today = BusinessTime.nowEat().toLocalDate();
        String status = normalizeStatus(statusFilter);
        String company = scopedQueryService.resolveRequestedCompanyScope(blank(companyId));
        String term = blank(search) == null ? null : search.trim();
        Pageable page = clamp(pageable);

        List<SubscriberHubRow> rows = repository.findRows(page, status, company, term, today).stream()
                .map(row -> mapRow(row, today))
                .toList();
        long total = repository.countRows(status, company, term, today);
        SubscriberHubKpiRow kpis = repository.kpis(company, term, today);

        return SubscriberHubResponse.builder()
                .kpis(toKpis(kpis))
                .rows(new PageImpl<>(rows, page, total))
                .query(SubscriberHubResponse.AppliedQuery.builder()
                        .page(page.getPageNumber())
                        .size(page.getPageSize())
                        .statusFilter(status)
                        .companyId(company)
                        .search(term)
                        .businessDate(today)
                        .kpiScope(KPI_SCOPE)
                        .build())
                .build();
    }

    static String normalizeStatus(String statusFilter) {
        String value = blank(statusFilter);
        if (value == null || value.equalsIgnoreCase("ALL")) {
            return null;
        }
        String upper = value.trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(upper)) {
            throw new ApiException("INVALID_STATUS_FILTER: expected one of ACTIVE, GRACE, EXPIRED, SUSPENDED",
                    HttpStatus.BAD_REQUEST);
        }
        return upper;
    }

    static Pageable clamp(Pageable pageable) {
        if (pageable == null || pageable.isUnpaged()) {
            return PageRequest.of(0, 25);
        }
        return PageRequest.of(Math.max(0, pageable.getPageNumber()),
                Math.max(1, Math.min(pageable.getPageSize(), MAX_PAGE_SIZE)));
    }

    private SubscriberHubRow mapRow(SubscriberHubRawRow raw, LocalDate today) {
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
                .status(raw.status())
                .isOnline(raw.online())
                .lastSeenAt(ApiTime.fromEat(raw.lastSeenAt()))
                .activeSessionId(raw.activeSessionId())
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

    static SubscriberHubKpis toKpis(SubscriberHubKpiRow k) {
        double onlinePct = k.allUsers() == 0 ? 0.0 : Math.round(k.online() * 1000.0 / k.allUsers()) / 10.0;
        return SubscriberHubKpis.builder()
                .allUsersCount(k.allUsers())
                .expiringIn7DaysCount(k.expiringIn7Days())
                .newThisWeekCount(k.newThisWeek())
                .onlineCount(k.online())
                .onlinePercentage(onlinePct)
                .atRiskCount(k.grace())
                .statusCounts(SubscriberHubKpis.StatusCounts.builder()
                        .active(k.active())
                        .grace(k.grace())
                        .expired(k.expired())
                        .suspended(k.suspended())
                        .build())
                .build();
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
