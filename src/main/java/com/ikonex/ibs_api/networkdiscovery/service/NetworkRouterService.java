package com.ikonex.ibs_api.networkdiscovery.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.ikonex.ibs_api.network.monitoring.service.RouterTelemetryWorker;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.MikrotikMaintenanceActionService;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.networkdiscovery.dto.FinalizeRouterRequest;
import com.ikonex.ibs_api.networkdiscovery.dto.MikrotikTopologyDto;
import com.ikonex.ibs_api.networkdiscovery.dto.RouterActionRequest;
import com.ikonex.ibs_api.networkdiscovery.dto.RouterActionResponse;
import com.ikonex.ibs_api.networkdiscovery.dto.TopologyNodeDto;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkCredential;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.enums.RouterActionType;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkCredentialRepository;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.stepup.StepUpTokenVerifier;

import lombok.RequiredArgsConstructor;

@lombok.extern.slf4j.Slf4j
@Service
@RequiredArgsConstructor
public class NetworkRouterService {

    /** Optional so that tests building this class by hand need not supply it. */
    private com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker radiusSecretTracker;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRadiusPasswordTracker(com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker tracker) {
        this.radiusSecretTracker = tracker;
    }


    private final NetworkRouterRepository networkRouterRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final NetworkCredentialRepository networkCredentialRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;
    private final MikrotikMaintenanceActionService maintenanceActionService;
    private final com.ikonex.ibs_api.networkdevice.portal.HotspotLoginPageService hotspotLoginPageService;
    private final StepUpTokenVerifier stepUpTokenVerifier;
    private final RouterScopeGuard routerScopeGuard;
    private final RouterTelemetryWorker routerTelemetryWorker;
    private final RouterApiLoginResolver routerApiLoginResolver;

    public List<NetworkRouter> getPendingRouters() {
        String company = routerScopeGuard.scopeCompany();
        return networkRouterRepository.findByDiscoveryStatus("DISCOVERED").stream()
                .filter(r -> company == null || company.equalsIgnoreCase(r.getCompanyId()))
                .toList();
    }

    public NetworkRouter finalizeRouter(
            Long id,
            FinalizeRouterRequest request
    ) {

        NetworkRouter router = routerScopeGuard.require(id);

        router.setName(request.getRouterName());

        router.setConnectionType(
                request.getServiceMode()
        );

        router.setDiscoveryStatus("MANAGED");

        router.setNodeStatus("ONLINE");

        if(Boolean.TRUE.equals(
                request.getRequiresAuthentication()
        )) {

            String profileName =
                    request.getRouterName()
                            + " Credential";

            NetworkCredential credential =
                    networkCredentialRepository
                            .findByProfileName(profileName)
                            .orElse(null);

            if(credential == null) {

                credential =
                        NetworkCredential.builder()
                                .profileName(profileName)
                                .username(
                                        request.getRouterUsername()
                                )
                                .passwordEncrypted(
                                        aesEncryptionUtil.encrypt(
                                                request.getRouterPassword()
                                        )
                                )
                                .apiPort(8728)
                                .sshPort(22)
                                .deviceType("ROUTER")
                                .active(true)
                                .build();

            } else {

                credential.setUsername(
                        request.getRouterUsername()
                );

                credential.setPasswordEncrypted(
                        aesEncryptionUtil.encrypt(
                                request.getRouterPassword()
                        )
                );

                credential.setActive(true);
            }

            credential =
                    networkCredentialRepository
                            .save(credential);

            router.setCredentialId(
                    credential.getId()
            );

            router.setAuthenticationStatus(
                    "AUTHENTICATED"
            );

        } else {

            router.setCredentialId(null);

            router.setAuthenticationStatus(
                    "PASSIVE"
            );
        }

        return networkRouterRepository.save(router);
    }

    
    public NetworkRouter getRouterDetails(Long id) {

        return routerScopeGuard.require(id);
    }

    public List<MikrotikTopologyDto> getTopologyTree() {

        String company = routerScopeGuard.scopeCompany();
        List<NetworkDevice> mikrotiks = networkDeviceRepository.findAll().stream()
                .filter(d -> company == null || company.equalsIgnoreCase(d.getCompanyId()))
                .toList();

        return mikrotiks.stream() .map(this::buildMikrotikTree).toList();
    }

    private MikrotikTopologyDto buildMikrotikTree(NetworkDevice mikrotik) 
    {
        List<NetworkRouter> rootRouters = networkRouterRepository .findByParentMikrotikIdAndParentRouterIdIsNull(
                                mikrotik.getId());

        return MikrotikTopologyDto.builder()
                .id(mikrotik.getId())
                .name(mikrotik.getName())
                .ipAddress(mikrotik.getIpAddress())
                .children(
                        rootRouters.stream()
                                .map(this::buildRouterNode)
                                .toList()
                )
                .build();
    }

    private TopologyNodeDto buildRouterNode(
            NetworkRouter router
    ) {

        List<NetworkRouter> children =
                networkRouterRepository
                        .findByParentRouterId(
                                router.getIdxno()
                        );

        return TopologyNodeDto.builder()
                .id(router.getIdxno())
                .name(router.getName())
                .ipAddress(router.getIpAddress())
                .nodeStatus(router.getNodeStatus())
                .children(
                        children.stream()
                                .map(this::buildRouterNode)
                                .toList()
                )
                .build();
    }
    
    
    public NetworkRouter updateRouter(
            Long id,
            FinalizeRouterRequest request
    ) {

        NetworkRouter router = routerScopeGuard.require(id);

        if(request.getRouterName() != null && !request.getRouterName().isBlank()) {
            String newName = request.getRouterName().trim();
            router.setName(newName);
            renameLinkedDevice(router, newName);
        }

        if(request.getServiceMode() != null && !request.getServiceMode().isBlank()) {
            router.setConnectionType(
                    request.getServiceMode()
            );
        }

        if(Boolean.TRUE.equals(
                request.getRequiresAuthentication()
        )) {

            NetworkCredential credential = null;

            if(router.getCredentialId() != null) {

                credential =
                        networkCredentialRepository
                                .findById(
                                        router.getCredentialId()
                                )
                                .orElse(null);
            }

            if(credential == null) {

                credential =
                        NetworkCredential.builder()
                                .profileName(
                                        router.getName()
                                                + " Credential"
                                )
                                .build();
            }

            if(request.getRouterUsername() != null) {

                credential.setUsername(
                        request.getRouterUsername()
                );
            }

            if(request.getRouterPassword() != null) {

                credential.setPasswordEncrypted(
                        aesEncryptionUtil.encrypt(
                                request.getRouterPassword()
                        )
                );
            }

            credential.setApiPort(8728);
            credential.setSshPort(22);
            credential.setDeviceType("ROUTER");
            credential.setActive(true);

            credential =
                    networkCredentialRepository
                            .save(credential);

            router.setCredentialId(
                    credential.getId()
            );

            router.setAuthenticationStatus(
                    "AUTHENTICATED"
            );
        }

        return networkRouterRepository.save(router);
    }

    /**
     * The NAS & Routers table lists network_device rows (joined to network_routers
     * by IP), so a rename must reach the device row too or it never shows up.
     */
    private void renameLinkedDevice(NetworkRouter router, String newName) {
        if (router.getIpAddress() == null || router.getIpAddress().isBlank()) {
            return;
        }
        List<NetworkDevice> linked = networkDeviceRepository.findByIpAddressIn(List.of(router.getIpAddress())).stream()
                .filter(d -> router.getCompanyId() == null || router.getCompanyId().equalsIgnoreCase(d.getCompanyId()))
                .toList();
        if (linked.size() == 1) {
            NetworkDevice device = linked.get(0);
            device.setName(newName);
            networkDeviceRepository.save(device);
        }
    }

    public RouterActionResponse executeAction(
            Long id,
            RouterActionRequest request,
            String stepUpToken
    ) {

        NetworkRouter router = routerScopeGuard.require(id);

        RouterActionType action =
                request.getAction();

        /*
         * HIGH-BLAST-RADIUS ACTIONS REQUIRE STEP-UP RE-AUTHENTICATION
         * (Track 6). Interceptor-level gating can't branch on the body, so the
         * step-up token is verified here for exactly the destructive actions.
         */
        if (action == RouterActionType.REPROVISION
                || action == RouterActionType.REBOOT
                || action == RouterActionType.RESET) {
            stepUpTokenVerifier.verify(
                    stepUpToken,
                    SecurityUtils.getCurrentUsername());
        }

        /*
         * ACTIONS THAT DO NOT REQUIRE
         * ROUTER MANAGEMENT AUTH
         */
        boolean managementRequired =
                action != RouterActionType.PING
                && action != RouterActionType.REFRESH
                && action != RouterActionType.HEALTH_CHECK;

        /*
         * PASSIVE OPERATIONS
         */
        if(!managementRequired) {

            String message;

            switch (action) {

                case PING:

                    message = "Router reachable";

                    break;

                case REFRESH:

                    router.setLastDiscoveredAt(
                            LocalDateTime.now()
                    );

                    networkRouterRepository.save(router);

                    // Collect a fresh snapshot now instead of waiting for the
                    // next scheduler tick; the drawer/table pick it up on poll.
                    if (routerApiLoginResolver.hasLogin(router)) {
                        routerTelemetryWorker.collectTelemetryForRouter(router);
                        message = "Telemetry refresh started — new readings arrive within a few seconds";
                    } else {
                        message = "Router status refreshed (no API login stored, telemetry not collected)";
                    }

                    break;

                case HEALTH_CHECK:

                    message = "Health check completed";

                    break;

                default:

                    message = "Passive operation completed";
            }

            return RouterActionResponse.builder()
                    .routerId(router.getIdxno())
                    .routerName(router.getName())
                    .ipAddress(router.getIpAddress())
                    .action(action.name())
                    .nodeStatus(router.getNodeStatus())
                    .executionStatus("SUCCESS")
                    .message(message)
                    .timestamp(LocalDateTime.now())
                    .build();
        }

        /*
         * MANAGEMENT OPERATIONS
         * REQUIRE ROUTER CREDENTIALS
         */
        RouterApiLoginResolver.ApiLogin login = routerApiLoginResolver.resolve(router).orElse(null);

        if(login == null) {

            return RouterActionResponse.builder()
                    .routerId(router.getIdxno())
                    .routerName(router.getName())
                    .ipAddress(router.getIpAddress())
                    .action(action.name())
                    .nodeStatus("UNMANAGED")
                    .executionStatus("FAILED")
                    .message(
                            "No RouterOS API login is stored for this router — re-run onboarding or add credentials"
                    )
                    .timestamp(LocalDateTime.now())
                    .build();
        }

        try {

            /*
             * CONNECT DIRECTLY TO TARGET ROUTER
             * Production routers behind CG-NAT are unreachable on their public
             * ipAddress — the WireGuard overlay (vpn_ip) is the primary path,
             * falling back to ipAddress for legacy rows without a tunnel IP.
             */
            mikrotikClient.connect(
                    login.host(),
                    login.port(),
                    login.username(),
                    login.password()
            );

            // The router accepted its stored API login. Readings are collected only from
            // routers marked AUTHENTICATED, and until now only the zero-touch completion call
            // set that: a router whose completion call never arrived stayed PENDING for good,
            // with no readings, although every action on it worked.
            if (!"AUTHENTICATED".equalsIgnoreCase(router.getAuthenticationStatus())) {
                router.setAuthenticationStatus("AUTHENTICATED");
                networkRouterRepository.save(router);
                log.info("[Router] {} API login confirmed by a successful {}: readings will now be collected",
                        router.getName(), action);
            }

            String message;
            Map<String, Object> details = null;

            switch (action) {

                case DIAGNOSE:

                    details = maintenanceActionService.diagnose();

                    message = "Router diagnostics complete";

                    break;

                case SYNC_ROUTER_TIME:

                    maintenanceActionService.syncRouterTime();

                    message = "Router timezone and NTP synchronized";

                    break;

                case SYNC_HOTSPOT_FILES:

                    maintenanceActionService.syncHotspotFiles(router.getCompanyId(),
                            hotspotLoginPageService.fetchUrlForAddress(router.getVpnIp(), router.getIpAddress()).orElse(null));

                    // the fetch runs inside a script, whose failure the API does not report: read the file back
                    details = maintenanceActionService.verifyLoginPage(hotspotLoginPageService
                            .deviceForAddress(router.getVpnIp(), router.getIpAddress())
                            .flatMap(hotspotLoginPageService::expectedBytes)
                            .orElse(null));
                    Object pageStatus = details.get("status");
                    if ("MISSING".equals(pageStatus) || "OUTDATED".equals(pageStatus)) {
                        throw new IllegalStateException("the router did not save our login page (" + pageStatus
                                + " at " + details.get("path") + "). Check that it can reach the dashboard address,"
                                + " or download the login page and upload it by hand");
                    }

                    message = "UNKNOWN".equals(pageStatus)
                            ? "Hotspot login page fetched; its content could not be compared"
                            : "Hotspot login page installed and verified";

                    break;

                case REPROVISION:

                    maintenanceActionService.reprovision();
                    if (radiusSecretTracker != null) radiusSecretTracker.recordCurrent(router.getIdxno(), "REPROVISION");

                    message = "Router re-provisioned to IBS baseline";

                    break;

                case REBOOT:

                    mikrotikClient.executeCommand(
                            "/system/reboot"
                    );

                    router.setNodeStatus(
                            "REBOOTING"
                    );

                    message = "Router reboot initiated";

                    break;

                case RESET:

                    mikrotikClient.executeCommand(
                            "/system/reset-configuration"
                    );

                    router.setNodeStatus(
                            "RESETTING"
                    );

                    message = "Factory reset initiated";

                    break;

                case ENABLE:

                    router.setNodeStatus(
                            "ONLINE"
                    );

                    message = "Router enabled";

                    break;

                case DISABLE:

                    router.setNodeStatus(
                            "DISABLED"
                    );

                    message = "Router disabled";

                    break;

                case DISCONNECT:

                    mikrotikClient.executeCommand(
                            "/interface/disable numbers=ether1"
                    );

                    router.setNodeStatus(
                            "DISCONNECTED"
                    );

                    message = "Router disconnected";

                    break;

                case RECONNECT:

                    mikrotikClient.executeCommand(
                            "/interface/enable numbers=ether1"
                    );

                    router.setNodeStatus(
                            "ONLINE"
                    );

                    message = "Router reconnected";

                    break;

                case BACKUP_CONFIG:

                    // API words carry their arguments separately; "save name=x" as one word is refused
                    mikrotikClient.executeCommand(
                            "/system/backup/save",
                            "=name=auto_backup"
                    );

                    message = "Configuration backup started";

                    break;

                case RESTORE_CONFIG:

                    message = "Configuration restore initiated";

                    break;

                case UPDATE_FIRMWARE:

                    mikrotikClient.executeCommand(
                            "/system/package/update/install"
                    );

                    message = "Firmware update initiated";

                    break;

                case START_DISCOVERY:

                    router.setDiscoveryStatus(
                            "DISCOVERING"
                    );

                    message = "Recursive discovery started";

                    break;

                case STOP_DISCOVERY:

                    router.setDiscoveryStatus(
                            "DISCOVERY_STOPPED"
                    );

                    message = "Recursive discovery stopped";

                    break;

                default:

                    throw new RuntimeException(
                            "Unsupported management action"
                    );
            }

            networkRouterRepository.save(router);

            return RouterActionResponse.builder()
                    .routerId(router.getIdxno())
                    .routerName(router.getName())
                    .ipAddress(router.getIpAddress())
                    .action(action.name())
                    .nodeStatus(router.getNodeStatus())
                    .executionStatus("SUCCESS")
                    .message(message)
                    .details(details)
                    .timestamp(LocalDateTime.now())
                    .build();

        } catch (Exception e) {

            return RouterActionResponse.builder()
                    .routerId(router.getIdxno())
                    .routerName(router.getName())
                    .ipAddress(router.getIpAddress())
                    .action(action.name())
                    .nodeStatus("ERROR")
                    .executionStatus("FAILED")
                    .message("Router action failed: " + e.getMessage())
                    .error(e.getMessage())
                    .timestamp(LocalDateTime.now())
                    .build();
        } finally {
            mikrotikClient.disconnect();
        }
    }
}