package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdevice.client.RouterOsReplies;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.portal.HotspotLoginPageCheck;
import com.ikonex.ibs_api.networkdevice.portal.HotspotLoginPageService;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.TunnelSettings;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.service.RouterApiLoginResolver;
import com.ikonex.ibs_api.common.util.BusinessTime;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads and the few safe changes the router operations page makes straight on a router over
 * the RouterOS API: log, scheduler, scripts, backups, IP services, hotspot timeouts and the
 * login page check. Callers check the router is in scope first.
 * <p>
 * Script and scheduler sources can hold passwords, so they are only returned when the
 * caller asks for them (SYSADMIN, decided by the controller).
 */
@Slf4j
@Service
public class RouterInspectionService {

    private static final int LOG_LIMIT = 300;
    /** Values the page offers; RouterOS accepts these as written. */
    static final List<String> IDLE_TIMEOUTS = List.of("none", "5m", "10m", "15m", "30m", "1h");
    static final List<String> KEEPALIVE_TIMEOUTS = List.of("none", "2m", "5m", "10m", "30m", "1h");
    private static final DateTimeFormatter BACKUP_NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private final RouterApiLoginResolver routerApiLoginResolver;
    private final MikrotikClientManager mikrotikClientManager;
    private final NetworkDeviceRepository deviceRepository;
    private final HotspotLoginPageService loginPageService;
    private final TunnelSettings tunnelSettings;
    private final RouterOverviewService overviewService;
    private final String controllerTunnelIp;
    private final String radiusSecret;

    public RouterInspectionService(RouterApiLoginResolver routerApiLoginResolver,
                                   MikrotikClientManager mikrotikClientManager,
                                   NetworkDeviceRepository deviceRepository,
                                   HotspotLoginPageService loginPageService,
                                   TunnelSettings tunnelSettings,
                                   RouterOverviewService overviewService,
                                   @Value("${ztp.controller.tunnel-ip:10.8.0.1}") String controllerTunnelIp,
                                   // same lookup order as the router set-up script and maintenance actions
                                   @Value("${radius.client.secret:${RADIUS_CLIENT_SECRET:${RADIUS_SHARED_SECRET:}}}") String radiusSecret) {
        this.routerApiLoginResolver = routerApiLoginResolver;
        this.mikrotikClientManager = mikrotikClientManager;
        this.deviceRepository = deviceRepository;
        this.loginPageService = loginPageService;
        this.tunnelSettings = tunnelSettings;
        this.overviewService = overviewService;
        this.controllerTunnelIp = controllerTunnelIp;
        this.radiusSecret = radiusSecret;
    }

    /** Newest first. */
    public List<Map<String, Object>> logs(NetworkRouter router) {
        List<Map<String, String>> rows = read(router, "/log/print");
        List<Map<String, Object>> result = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0 && result.size() < LOG_LIMIT; i--) {
            Map<String, String> row = rows.get(i);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("time", row.get("time"));
            item.put("topics", row.get("topics"));
            item.put("message", row.get("message"));
            result.add(item);
        }
        return result;
    }

    public List<Map<String, Object>> scheduler(NetworkRouter router, boolean withSource) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, String> row : read(router, "/system/scheduler/print")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", row.get("name"));
            item.put("startDate", row.get("start-date"));
            item.put("startTime", row.get("start-time"));
            item.put("interval", row.get("interval"));
            item.put("nextRun", row.get("next-run"));
            item.put("runCount", row.get("run-count"));
            item.put("disabled", "true".equals(row.get("disabled")));
            item.put("onEvent", withSource ? row.get("on-event") : null);
            result.add(item);
        }
        return result;
    }

    public List<Map<String, Object>> scripts(NetworkRouter router, boolean withSource) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, String> row : read(router, "/system/script/print")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", row.get("name"));
            item.put("owner", row.get("owner"));
            item.put("lastStarted", row.get("last-started"));
            item.put("runCount", row.get("run-count"));
            item.put("source", withSource ? row.get("source") : null);
            result.add(item);
        }
        return result;
    }

    public List<Map<String, Object>> backups(NetworkRouter router) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, String> row : read(router, "/file/print")) {
            String type = row.get("type");
            String name = row.get("name");
            boolean backup = (type != null && type.contains("backup")) || (name != null && name.endsWith(".backup"));
            if (!backup) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name);
            item.put("sizeBytes", HotspotLoginPageCheck.parseSize(row.get("size")));
            item.put("createdAt", row.get("creation-time") != null ? row.get("creation-time") : row.get("last-modified"));
            result.add(item);
        }
        result.sort((a, b) -> String.valueOf(b.get("createdAt")).compareTo(String.valueOf(a.get("createdAt"))));
        return result;
    }

    /** Saves a binary backup on the router itself, named ibs-yyyyMMdd-HHmm.backup. */
    public Map<String, Object> createBackup(NetworkRouter router) {
        String name = "ibs-" + LocalDateTime.now(RouterOverviewService.NAIROBI).format(BACKUP_NAME);
        try (MikrotikConnection conn = open(router)) {
            List<Map<String, String>> reply = conn.executeCommand("/system/backup/save", "=name=" + name);
            String trap = trapMessage(reply);
            if (trap != null) {
                throw new ApiException("The router refused the backup: " + trap
                        + ". The dashboard's RouterOS user may lack the policy needed to save backups.",
                        HttpStatus.CONFLICT);
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw unreachable(router, e);
        }
        return Map.of("name", name + ".backup");
    }

    /** IP services (WinBox, web, API, SSH...) with port, allowed addresses and on/off. */
    public List<Map<String, Object>> services(NetworkRouter router) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, String> row : read(router, "/ip/service/print")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", row.get("name"));
            item.put("port", row.get("port"));
            item.put("address", row.get("address"));
            item.put("disabled", "true".equals(row.get("disabled")));
            result.add(item);
        }
        return result;
    }

    /**
     * Turns WinBox on or off. The web service has no switch: it serves the hotspot login
     * page, so turning it off takes every captive portal on the router down.
     */
    public List<Map<String, Object>> setWinbox(NetworkRouter router, boolean enabled) {
        try (MikrotikConnection conn = open(router)) {
            String id = conn.executeCommand("/ip/service/print", "?name=winbox").stream()
                    .filter(RouterOsReplies::isRecord)
                    .map(r -> r.get(".id"))
                    .findFirst()
                    .orElseThrow(() -> new ApiException("The router has no WinBox service", HttpStatus.CONFLICT));
            String trap = trapMessage(conn.executeCommand("/ip/service/set", "=.id=" + id,
                    "=disabled=" + (enabled ? "no" : "yes")));
            if (trap != null) {
                throw new ApiException("The router refused the change: " + trap, HttpStatus.CONFLICT);
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw unreachable(router, e);
        }
        return services(router);
    }

    /**
     * Hotspot servers, the timeouts of the "default" user profile (the one RADIUS logins get
     * when RADIUS names no other) and whether the router serves our current login page.
     */
    public Map<String, Object> hotspot(NetworkRouter router) {
        Integer expectedBytes = device(router).flatMap(loginPageService::expectedBytes).orElse(null);
        try (MikrotikConnection conn = open(router)) {
            List<Map<String, Object>> servers = new ArrayList<>();
            for (Map<String, String> row : records(conn.executeCommand("/ip/hotspot/print"))) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", row.get("name"));
                item.put("interface", row.get("interface"));
                item.put("profile", row.get("profile"));
                item.put("addressPool", row.get("address-pool"));
                item.put("addressesPerMac", row.get("addresses-per-mac"));
                item.put("disabled", "true".equals(row.get("disabled")));
                servers.add(item);
            }
            Map<String, String> profile = records(conn.executeCommand("/ip/hotspot/user/profile/print", "?name=default"))
                    .stream().findFirst().orElse(Map.of());

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("servers", servers);
            result.put("idleTimeout", profile.get("idle-timeout"));
            result.put("keepaliveTimeout", profile.get("keepalive-timeout"));
            result.put("sharedUsers", profile.get("shared-users"));
            result.put("idleTimeoutOptions", IDLE_TIMEOUTS);
            result.put("keepaliveTimeoutOptions", KEEPALIVE_TIMEOUTS);
            result.put("loginPage", HotspotLoginPageCheck.check((command, words) -> {
                try {
                    return conn.executeCommand(command, words);
                } catch (IOException e) {
                    throw new IllegalStateException(e.getMessage(), e);
                }
            }, expectedBytes));
            return result;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw unreachable(router, e);
        }
    }

    /** Sets idle and keepalive timeouts on the "default" hotspot user profile; null leaves one as it is. */
    public Map<String, Object> updateHotspotTimeouts(NetworkRouter router, String idleTimeout, String keepaliveTimeout) {
        if (idleTimeout != null && !IDLE_TIMEOUTS.contains(idleTimeout)) {
            throw new ApiException("Idle timeout must be one of " + IDLE_TIMEOUTS, HttpStatus.BAD_REQUEST);
        }
        if (keepaliveTimeout != null && !KEEPALIVE_TIMEOUTS.contains(keepaliveTimeout)) {
            throw new ApiException("Keepalive timeout must be one of " + KEEPALIVE_TIMEOUTS, HttpStatus.BAD_REQUEST);
        }
        if (idleTimeout == null && keepaliveTimeout == null) {
            return hotspot(router);
        }
        try (MikrotikConnection conn = open(router)) {
            String id = records(conn.executeCommand("/ip/hotspot/user/profile/print", "?name=default")).stream()
                    .map(r -> r.get(".id"))
                    .findFirst()
                    .orElseThrow(() -> new ApiException("The router has no default hotspot user profile", HttpStatus.CONFLICT));
            List<String> words = new ArrayList<>();
            words.add("=.id=" + id);
            if (idleTimeout != null) words.add("=idle-timeout=" + idleTimeout);
            if (keepaliveTimeout != null) words.add("=keepalive-timeout=" + keepaliveTimeout);
            String trap = trapMessage(conn.executeCommand("/ip/hotspot/user/profile/set", words.toArray(String[]::new)));
            if (trap != null) {
                throw new ApiException("The router refused the change: " + trap, HttpStatus.CONFLICT);
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw unreachable(router, e);
        }
        return hotspot(router);
    }

    /** Connection details without secrets: what the Connection & RADIUS panel shows to every admin. */
    public Map<String, Object> connection(NetworkRouter router) {
        Map<String, Object> result = new LinkedHashMap<>();
        RouterApiLoginResolver.ApiLogin login = routerApiLoginResolver.resolve(router).orElse(null);
        result.put("apiHost", RouterApiLoginResolver.connectHost(router));
        result.put("apiUsername", login == null ? null : login.username());
        result.put("apiPort", login == null ? router.getApiPort() : Integer.valueOf(login.port()));
        result.put("hasApiPassword", login != null && login.password() != null && !login.password().isBlank());
        result.put("radiusServer", controllerTunnelIp);
        result.put("hasRadiusSecret", radiusSecret != null && !radiusSecret.isBlank());

        NetworkDevice device = device(router).orElse(null);
        boolean leaseActive = device != null && device.getWinboxTunnelPort() != null
                && device.getTunnelExpiresAt() != null && device.getTunnelExpiresAt().isAfter(BusinessTime.nowEat());
        result.put("deviceId", device == null ? null : device.getId());
        result.put("remoteAccessEnabled", tunnelSettings.isEnabled());
        result.put("winboxEndpoint", leaseActive ? tunnelSettings.getPublicIp() + ":" + device.getWinboxTunnelPort() : null);
        result.put("webConsoleUrl", leaseActive && Boolean.TRUE.equals(device.getWebfigProxyEnabled())
                ? "https://webfig-" + device.getId() + "." + tunnelSettings.getWebfigHostSuffix() + "/" : null);
        result.put("tunnelExpiresAt", leaseActive ? device.getTunnelExpiresAt() : null);
        result.put("tunnelAuthorizedIp", leaseActive ? device.getTunnelAuthorizedIp() : null);
        return result;
    }

    /** The RouterOS API password and the RADIUS secret. SYSADMIN only, enforced by the controller. */
    public Map<String, Object> secrets(NetworkRouter router) {
        RouterApiLoginResolver.ApiLogin login = routerApiLoginResolver.resolve(router).orElse(null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("apiUsername", login == null ? null : login.username());
        result.put("apiPassword", login == null ? null : login.password());
        result.put("radiusSecret", radiusSecret == null || radiusSecret.isBlank() ? null : radiusSecret);
        return result;
    }

    private Optional<NetworkDevice> device(NetworkRouter router) {
        Long deviceId = overviewService.deviceId(router.getIdxno());
        return deviceId == null ? Optional.empty() : deviceRepository.findById(deviceId);
    }

    private List<Map<String, String>> read(NetworkRouter router, String command, String... words) {
        try (MikrotikConnection conn = open(router)) {
            List<Map<String, String>> reply = conn.executeCommand(command, words);
            String trap = trapMessage(reply);
            if (trap != null) {
                throw new ApiException("The router refused " + command + ": " + trap, HttpStatus.CONFLICT);
            }
            return records(reply);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw unreachable(router, e);
        }
    }

    private MikrotikConnection open(NetworkRouter router) {
        RouterApiLoginResolver.ApiLogin login = routerApiLoginResolver.resolve(router)
                .orElseThrow(() -> new ApiException(
                        "No RouterOS API login is stored for this router — re-run onboarding or add credentials",
                        HttpStatus.CONFLICT));
        return mikrotikClientManager.openConnectionPlaintext(login.host(), login.port(), login.username(), login.password());
    }

    static String trapMessage(List<Map<String, String>> reply) {
        for (Map<String, String> sentence : reply) {
            String word = sentence.get(RouterOsReplies.REPLY_KEY) != null
                    ? sentence.get(RouterOsReplies.REPLY_KEY) : sentence.get("type");
            if ("!trap".equals(word) || "!fatal".equals(word)) {
                String message = sentence.get("message");
                return message == null || message.isBlank() ? "error" : message;
            }
        }
        return null;
    }

    private static List<Map<String, String>> records(List<Map<String, String>> reply) {
        return reply.stream().filter(RouterOsReplies::isRecord).toList();
    }


    private static ApiException unreachable(NetworkRouter router, Exception e) {
        log.warn("Router operations call to {} failed: {}", router.getName(), e.getMessage());
        return new ApiException("Router " + router.getName() + " did not answer over the RouterOS API: " + e.getMessage(),
                HttpStatus.BAD_GATEWAY);
    }
}
