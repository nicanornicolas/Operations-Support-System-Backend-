package com.ikonex.ibs_api.domain.investor.dto;

import com.ikonex.ibs_api.network.monitoring.entity.RouterHealthSnapshot;

import java.time.LocalDateTime;

/**
 * Read-only router visibility for investor (role 04) and admin (01) scopes.
 * Never exposes provisioning/management actions.
 */
public record InvestorRouterListItem(
        Long routerId,
        String routerName,
        String model,
        String ipAddress,
        String stationName,
        Boolean status,
        LocalDateTime lastOnline,
        String uptime,
        RouterHealthSnapshot snapshotTraits
) {
}