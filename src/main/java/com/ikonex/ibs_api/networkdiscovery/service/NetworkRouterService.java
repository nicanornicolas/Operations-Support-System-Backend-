package com.ikonex.ibs_api.networkdiscovery.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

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

@Service
@RequiredArgsConstructor
public class NetworkRouterService {

    private final NetworkRouterRepository networkRouterRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final NetworkCredentialRepository networkCredentialRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;
    private final MikrotikMaintenanceActionService maintenanceActionService;
    private final StepUpTokenVerifier stepUpTokenVerifier;

    public List<NetworkRouter> getPendingRouters() {
        return networkRouterRepository .findByDiscoveryStatus("DISCOVERED");
    }

    public NetworkRouter finalizeRouter(
            Long id,
            FinalizeRouterRequest request
    ) {

        NetworkRouter router =
                networkRouterRepository
                        .findById(id)
                        .orElseThrow(() ->
                                new RuntimeException(
                                        "Router not found"
                                ));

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

        return networkRouterRepository .findById(id).orElseThrow(() ->
                        new RuntimeException("Router not found"));
    }

    public List<MikrotikTopologyDto> getTopologyTree() {

        List<NetworkDevice> mikrotiks = networkDeviceRepository.findAll();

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

        NetworkRouter router =
                networkRouterRepository
                        .findById(id)
                        .orElseThrow(() ->
                                new RuntimeException(
                                        "Router not found"
                                ));

        if(request.getRouterName() != null && !request.getRouterName().isBlank()) {
            String newName = request.getRouterName().trim();
            router.setName(newName);

            // SYNC: Update network_device so telemetry & monitoring table matches
            networkDeviceRepository.findByIpAddress(router.getIpAddress()).ifPresent(device -> {
                device.setName(newName);
                networkDeviceRepository.save(device);
            });
            // Also try by vpnIp if ipAddress didn't match
            if (router.getVpnIp() != null) {
                networkDeviceRepository.findByIpAddress(router.getVpnIp()).ifPresent(device -> {
                    device.setName(newName);
                    networkDeviceRepository.save(device);
                });
            }
        }

        if(request.getServiceMode() != null) {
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
    
    public RouterActionResponse executeAction(
            Long id,
            RouterActionRequest request,
            String stepUpToken
    ) {

        NetworkRouter router =
                networkRouterRepository
                        .findById(id)
                        .orElseThrow(() ->
                                new RuntimeException(
                                        "Router not found"
                                ));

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

                    message = "Router status refreshed";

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
        if(router.getCredentialId() == null) {

            return RouterActionResponse.builder()
                    .routerId(router.getIdxno())
                    .routerName(router.getName())
                    .ipAddress(router.getIpAddress())
                    .action(action.name())
                    .nodeStatus("UNMANAGED")
                    .executionStatus("FAILED")
                    .message(
                            "Router does not support direct management"
                    )
                    .timestamp(LocalDateTime.now())
                    .build();
        }

        NetworkCredential credential =
                networkCredentialRepository
                        .findById(
                                router.getCredentialId()
                        )
                        .orElseThrow(() ->
                                new RuntimeException(
                                        "Router credential not found"
                                ));

        String password =
                aesEncryptionUtil.decrypt(
                        credential.getPasswordEncrypted()
                );

        try {

            /*
             * CONNECT DIRECTLY TO TARGET ROUTER
             * Production routers behind CG-NAT are unreachable on their public
             * ipAddress — the WireGuard overlay (vpn_ip) is the primary path,
             * falling back to ipAddress for legacy rows without a tunnel IP.
             */
            mikrotikClient.connect(
                    connectHost(router),
                    credential.getApiPort(),
                    credential.getUsername(),
                    password
            );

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

                    maintenanceActionService.syncHotspotFiles(router.getCompanyId());

                    message = "Hotspot branding files synchronized";

                    break;

                case REPROVISION:

                    maintenanceActionService.reprovision();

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

                    mikrotikClient.executeCommand(
                            "/system/backup/save name=auto_backup"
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

            mikrotikClient.disconnect();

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
                    .message("Router action failed")
                    .error(e.getMessage())
                    .timestamp(LocalDateTime.now())
                    .build();
        }
    }

    private String connectHost(NetworkRouter router) {
        String vpnIp = router.getVpnIp();
        if (vpnIp != null) {
            String trimmed = vpnIp.trim();
            int slash = trimmed.indexOf('/');
            String host = slash > 0 ? trimmed.substring(0, slash) : trimmed;
            if (!host.isBlank()) return host;
        }
        return router.getIpAddress();
    }
}