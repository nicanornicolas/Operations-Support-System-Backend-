package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class ServicePlaneOrchestrator {

    /** Optional so that tests building this class by hand need not supply it. */
    private com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker radiusSecretTracker;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRadiusPasswordTracker(com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker tracker) {
        this.radiusSecretTracker = tracker;
    }


    private final MikrotikClientManager mikrotikClientManager;
    private final NetworkRouterRepository networkRouterRepository;

    @Value("${wireguard.server.tunnel-ip:10.8.0.1}")
    private String radiusServerIp;

    // The secret FreeRADIUS accepts from the tunnel network. Same lookup order as router set-up
    // scripts (ScriptTemplateEngine) and maintenance actions: RADIUS_CLIENT_SECRET first. On
    // 2026-10-10 RADIUS_NAS_SECRET held a different value, so reading it first here would have
    // replaced a working router's RADIUS entry with one FreeRADIUS rejects.
    // No committed default: startup fails if none is set.
    @Value("${radius.client.secret:${RADIUS_CLIENT_SECRET:${RADIUS_SHARED_SECRET:${radius.nas.default-secret:${RADIUS_NAS_SECRET}}}}}")
    private String radiusSecret;

    public void provisionAaaServicePlane(Long routerIdxno, String targetLanInterface) {
        NetworkRouter router = networkRouterRepository.findById(routerIdxno)
                .orElseThrow(() -> new ApiException("Router not found with ID: " + routerIdxno, HttpStatus.NOT_FOUND));

        if (router.getVpnIp() == null || router.getVpnIp().isBlank()) {
            throw new ApiException(
                    "Router '" + router.getName() + "' has no VPN IP assigned. Onboard via WireGuard first.",
                    HttpStatus.PRECONDITION_FAILED
            );
        }

        provisionAaaServicePlane(router, targetLanInterface);
    }

    public void provisionAaaServicePlane(NetworkRouter router, String targetLanInterface) {
        log.info("Provisioning Service Plane (AAA, PPPoE, Hotspot) on Router: {} [{}]", router.getName(), router.getVpnIp());

        try (MikrotikConnection conn = mikrotikClientManager.openConnection(
                router.getVpnIp(),
                router.getApiPort() != null ? router.getApiPort() : 8728,
                router.getRouterUsername(),
                router.getRouterPassword())) {

            List<Map<String, String>> existingRadius = conn.executeCommand("/radius/print");
            for (Map<String, String> entry : existingRadius) {
                String id = entry.get(".id");
                if (id != null) {
                    conn.executeCommand("/radius/remove", "=.id=" + id);
                    log.debug("Removed existing RADIUS entry: {}", id);
                }
            }

            conn.executeCommand("/radius/add",
                    "=address=" + radiusServerIp,
                    "=secret=" + radiusSecret,
                    "=service=ppp,hotspot",
                    "=timeout=3s");
            if (radiusSecretTracker != null) radiusSecretTracker.recordGiven(router.getIdxno(), radiusSecret, "DIRECT_LINK");

            conn.executeCommand("/ppp/aaa/set",
                    "=use-radius=yes",
                    "=accounting=yes",
                    "=interim-update=5m");

            boolean pppoeExists = conn.executeCommand(
                    "/interface/pppoe-server/server/print",
                    "?service-name=IBS-PPPoE"
            ).stream().anyMatch(s -> "!re".equals(s.get("type")));

            if (!pppoeExists) {
                conn.executeCommand(
                        "/interface/pppoe-server/server/add",
                        "=service-name=IBS-PPPoE",
                        "=interface=" + targetLanInterface,
                        "=default-profile=default",
                        "=authentication=pap,chap,mschap1,mschap2",
                        "=disabled=no",
                        "=one-session-per-host=yes");
                log.debug("Created PPPoE Server on interface {}", targetLanInterface);
            } else {
                log.debug("PPPoE Server 'IBS-PPPoE' already exists, skipping creation");
            }

            conn.executeCommand("/ip/dns/set", "=allow-remote-requests=yes");

            boolean ruleExists = conn.executeCommand(
                    "/ip/firewall/filter/print",
                    "?comment=Block DNS Amplification from WAN"
            ).stream().anyMatch(s -> "!re".equals(s.get("type")));

            if (!ruleExists) {
                conn.executeCommand(
                        "/ip/firewall/filter/add",
                        "=chain=input",
                        "=in-interface=ether1",
                        "=protocol=udp",
                        "=dst-port=53",
                        "=action=drop",
                        "=comment=Block DNS Amplification from WAN");
            }

            router.setPppoeEnabled(true);
            router.setHotspotEnabled(true);
            router.setNodeStatus("ACTIVE");
            networkRouterRepository.save(router);

            log.info("Successfully provisioned AAA and PPPoE on router {}", router.getName());

        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException("AAA service plane provisioning failed: " + e.getMessage(), HttpStatus.BAD_GATEWAY);
        }
    }
}