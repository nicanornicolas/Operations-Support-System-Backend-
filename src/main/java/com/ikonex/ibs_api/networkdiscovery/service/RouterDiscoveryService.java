package com.ikonex.ibs_api.networkdiscovery.service;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.notification.RouterNotificationService;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.networkdevice.util.RouterCredentialService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class RouterDiscoveryService {

    private final NetworkDeviceRepository networkDeviceRepository;
    private final NetworkRouterRepository networkRouterRepository;
    private final RouterNotificationService routerNotificationService;
    private final RouterCredentialService routerCredentialService;
    private final MikrotikClient mikrotikClient;
    private final TenantRunner tenantRunner;

    public void discoverRouters() {

        // C-07: ARP sweeps are quarantined by default. Only NASes explicitly
        // opted in (network_device.arp_discovery_enabled = true) are scanned,
        // protecting edge-router memory from ARP table churn on busy POPs.
        List<NetworkDevice> mikrotiks = networkDeviceRepository.findByActiveTrueAndArpDiscoveryEnabledTrue();

        if (mikrotiks.isEmpty()) {
            log.info("Router discovery cycle skipped: no MikroTik has ARP discovery enabled "
                    + "(network_device.arp_discovery_enabled = true).");
            return;
        }

        log.info("Starting router discovery for {} MikroTik(s)", mikrotiks.size());

        // each MikroTik is scanned under its own company: discovered routers are filed there
        tenantRunner.forEachByCompany("job:router-discovery", mikrotiks, NetworkDevice::getCompanyId, mikrotik -> {

            try {

                log.info("Scanning MikroTik: {} ({})", mikrotik.getName(), mikrotik.getIpAddress());

                String password = routerCredentialService.decryptWithFallback(
                        mikrotik.getPassword(),
                        newGcmCiphertext -> {
                            // Opportunistic migration: persist upgraded AES-256-GCM ciphertext
                            mikrotik.setPassword(newGcmCiphertext);
                            networkDeviceRepository.save(mikrotik);
                        }
                );

                mikrotikClient.connect(mikrotik.getIpAddress(),mikrotik.getPort(),mikrotik.getUsername(),password);

                List<Map<String, String>> arpTable = mikrotikClient.executeCommand("/ip/arp/print");

                processArpTable(arpTable, mikrotik.getId(), mikrotik.getCompanyId());

                mikrotik.setOnline(true);
                mikrotik.setLastCheckedAt(LocalDateTime.now());
                mikrotik.setLastSeenAt(LocalDateTime.now());
                mikrotik.setDescription("ONLINE");

                networkDeviceRepository.save(mikrotik);

                log.info("Discovery successful for MikroTik: {}",mikrotik.getName());

            } 
            catch (Exception e) {

                String error = e.getMessage();

                log.warn("Skipping MikroTik {} -> {}",mikrotik.getName(),error);

                mikrotik.setOnline(false);
                mikrotik.setLastCheckedAt(LocalDateTime.now());

                if (error != null && error.toLowerCase().contains("invalid credentials")) {
                    mikrotik.setDescription("AUTH_FAILED");

                } else if (error != null &&
                        (
                         error.toLowerCase().contains("timeout") ||
                         error.toLowerCase().contains("refused") ||
                         error.toLowerCase().contains("unreachable")
                        )) {

                    mikrotik.setDescription("OFFLINE");

                } else 
                    {
                    mikrotik.setDescription("DISCOVERY_FAILED");
                   }
                networkDeviceRepository.save(mikrotik);
            } finally {

                try {

                    mikrotikClient.disconnect();

                } catch (Exception ignored) {
                }
            }
        });
        log.info("Router discovery cycle completed.");
    }

    private void processArpTable(
            List<Map<String, String>> arpTable,
            Long mikrotikId,
            String mikrotikCompanyId   // tenancy: a discovered router belongs to its MikroTik's company
    ) {

        for (Map<String, String> row : arpTable) {

            String ip =
                    row.getOrDefault(
                            "address",
                            null
                    );

            String mac =
                    row.getOrDefault(
                            "mac-address",
                            null
                    );

            String interfaceName =
                    row.getOrDefault(
                            "interface",
                            null
                    );

            if (mac == null || ip == null) {
                continue;
            }

            /*
             * DEFAULT STATES
             */
            String nodeStatus = "PASSIVE";

            String authStatus = "PENDING";

            String routerType = "UNKNOWN";

            /*
             * DETECT MANAGEMENT CAPABILITY
             */
            try {

                mikrotikClient.connect(
                        ip,
                        8728,
                        "",
                        ""
                );

                nodeStatus = "MANAGED";

                authStatus = "NO_AUTH";

                routerType = "MIKROTIK";

                mikrotikClient.disconnect();

            } catch (Exception e) {

                String error =
                        e.getMessage() != null
                                ? e.getMessage().toLowerCase()
                                : "";

                /*
                 * API EXISTS BUT AUTH REQUIRED
                 */
                if (error.contains("invalid credentials")) {

                    nodeStatus = "MANAGED";

                    authStatus = "AUTH_REQUIRED";

                    routerType = "MIKROTIK";

                }
                /*
                 * API DISABLED
                 */
                else if (error.contains("refused")) {

                    nodeStatus = "PASSIVE";

                    authStatus = "API_DISABLED";
                }
                /*
                 * TIMEOUT
                 */
                else if (error.contains("timeout")) {

                    nodeStatus = "PASSIVE";

                    authStatus = "UNREACHABLE";
                }
                /*
                 * UNKNOWN DEVICE
                 */
                else {

                    nodeStatus = "PASSIVE";

                    authStatus = "UNKNOWN_DEVICE";
                }
            }

            /*
             * CPE CLASSIFICATION (ADR-03/C-07): non-managed ARP rows are
             * downstream CPEs (e.g. Tenda routers), never inventory routers.
             * They are tagged router_role='CPE' and a later correlation pass
             * (CpeCorrelationNamingService) renames them from radacct evidence.
             */
            boolean isManaged = "MIKROTIK".equalsIgnoreCase(routerType);
            String routerRole = isManaged ? null : "CPE";

            /*
             * CHECK IF ROUTER EXISTS
             */
            var existingRouter =
                    networkRouterRepository
                            .findByMacAddress(mac);

            NetworkRouter router;

            /*
             * UPDATE EXISTING ROUTER
             */
            if (existingRouter.isPresent()) {

                router = existingRouter.get();

                /*
                 * UPDATE ONLY DYNAMIC FIELDS
                 */
                router.setIpAddress(ip);

                router.setNodeStatus(nodeStatus);

                router.setAuthenticationStatus(
                        authStatus
                );

                router.setParentMikrotikId(
                        mikrotikId
                );

                router.setInterfaceUplink(
                        interfaceName
                );

                router.setRouterType(
                        routerType
                );

                if (router.getRouterRole() == null && !isManaged) {
                    router.setRouterRole("CPE");
                }

                router.setLastDiscoveredAt(
                        LocalDateTime.now()
                );

                /*
                 * AUTO RECOVERY
                 */
                if ("OFFLINE".equalsIgnoreCase(
                        router.getNodeStatus()
                )) {

                    router.setNodeStatus(
                            nodeStatus
                    );
                }

                log.info(
                        "Updated existing router: {} | status={} | auth={}",
                        ip,
                        nodeStatus,
                        authStatus
                );

            }
            /*
             * CREATE NEW ROUTER
             */
            else {

                router =
                        NetworkRouter.builder()
                                .name("UNREGISTERED")
                                .ipAddress(ip)
                                .macAddress(mac)
                                .interfaceUplink(interfaceName)
                                .parentMikrotikId(mikrotikId)
                                .companyId(mikrotikCompanyId)
                                .routerType(routerType)
                                .routerRole(routerRole)
                                .discoveryStatus("DISCOVERED")
                                .authenticationStatus(authStatus)
                                .nodeStatus(nodeStatus)
                                .autoDiscovered(true)
                                .dateAdded(LocalDateTime.now())
                                .lastDiscoveredAt(
                                        LocalDateTime.now()
                                )
                                .build();

                routerNotificationService
                        .sendNewRouterDetected(
                                mikrotikCompanyId,
                                ip,
                                mac,
                                interfaceName
                        );

                log.info("New router discovered: {} | status={} | auth={}",
                        ip,
                        nodeStatus,
                        authStatus
                );
            }
   
            networkRouterRepository.save(router);
        }
    }
}