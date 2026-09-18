package com.ikonex.ibs_api.networkdevice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * Track 1 remote-access tunnel configuration (production contract).
 *
 * All values are resolved from environment variables with the production
 * defaults baked in. {@code tunnel.enabled=false} is the global emergency
 * kill-switch — every relay is refused (allocator + startup) when disabled.
 */
@Component
public class TunnelSettings {

    private final String publicIp;
    private final String webfigHostSuffix;
    private final int winboxPortRangeStart;
    private final int winboxPortRangeEnd;
    private final int winboxTargetPort;
    private final int webfigLoopbackPort;
    private final int webfigTargetPort;
    private final int leaseHours;
    private final int idleMinutes;
    private final boolean enabled;
    private final boolean webfigEnabled;
    private final List<String> allowedCompanies;

    public TunnelSettings(
            @Value("${app.public-ip:92.205.59.234}") String publicIp,
            @Value("${tunnel.webfig-host-suffix:beesmartbedak.com}") String webfigHostSuffix,
            @Value("${tunnel.winbox.port-range-start:50000}") int winboxPortRangeStart,
            @Value("${tunnel.winbox.port-range-end:55000}") int winboxPortRangeEnd,
            @Value("${tunnel.winbox.target-port:8291}") int winboxTargetPort,
            @Value("${tunnel.webfig.loopback-port:46800}") int webfigLoopbackPort,
            @Value("${tunnel.webfig.target-port:80}") int webfigTargetPort,
            @Value("${tunnel.lease-hours:2}") int leaseHours,
            @Value("${tunnel.idle-minutes:60}") int idleMinutes,
            @Value("${tunnel.enabled:true}") boolean enabled,
            @Value("${tunnel.webfig.enabled:true}") boolean webfigEnabled,
            @Value("${tunnel.allowed-companies:}") String allowedCompaniesCsv) {
        this.publicIp = publicIp;
        this.webfigHostSuffix = webfigHostSuffix;
        this.winboxPortRangeStart = winboxPortRangeStart;
        this.winboxPortRangeEnd = winboxPortRangeEnd;
        this.winboxTargetPort = winboxTargetPort;
        this.webfigLoopbackPort = webfigLoopbackPort;
        this.webfigTargetPort = webfigTargetPort;
        this.leaseHours = leaseHours;
        this.idleMinutes = idleMinutes;
        this.enabled = enabled;
        this.webfigEnabled = webfigEnabled;
        this.allowedCompanies = splitCsv(allowedCompaniesCsv);
    }

    public String getPublicIp() { return publicIp; }
    public String getWebfigHostSuffix() { return webfigHostSuffix; }
    public int getWinboxPortRangeStart() { return winboxPortRangeStart; }
    public int getWinboxPortRangeEnd() { return winboxPortRangeEnd; }
    public int getWinboxTargetPort() { return winboxTargetPort; }
    public int getWebfigLoopbackPort() { return webfigLoopbackPort; }
    public int getWebfigTargetPort() { return webfigTargetPort; }
    public int getLeaseHours() { return leaseHours; }
    public int getIdleMinutes() { return idleMinutes; }
    public boolean isEnabled() { return enabled; }
    public boolean isWebfigEnabled() { return webfigEnabled; }

    /**
     * Company-allowlist check. An empty list (unconfigured) allows all; a
     * configured list is enforced strictly for both the tunnel allocator and
     * the hotspot branding endpoint.
     */
    public boolean isCompanyAllowed(String companyId) {
        if (allowedCompanies.isEmpty()) return true;
        return companyId != null && allowedCompanies.contains(companyId.trim());
    }

    private static List<String> splitCsv(String csv) {
        if (csv == null || csv.isBlank()) return List.of();
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();
    }
}