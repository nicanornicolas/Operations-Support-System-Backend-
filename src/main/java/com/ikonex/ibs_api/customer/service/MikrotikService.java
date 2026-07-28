package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class MikrotikService {
    private final NetworkDeviceRepository networkDeviceRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;

    /**
     * Deprecated because a username alone cannot identify which router holds the active PPPoE session.
     * Legacy callers are resolved through the PPPoE account repository and delegated to disconnectUser(PppoeAccount).
     */
    @Deprecated(forRemoval = true)
    public void disconnectUser(String username) {
        log.warn("Deprecated disconnectUser(String) called for {}; pass PppoeAccount so router target is explicit", username);
        PppoeAccount account = pppoeAccountRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalStateException("Cannot disconnect PPPoE user " + username + " because no PppoeAccount exists"));
        disconnectUser(account);
    }

    public void disconnectUser(PppoeAccount account) {
        executeOnRouter(account, () -> removeActiveSession(account), "disconnect active PPPoE session");
    }

    public void provisionPppoeSecret(PppoeAccount account, String plainPassword, PppoePackage pppoePackage) {
        log.info("Skipping direct MikroTik PPPoE secret provisioning for {} because PPPoE is RADIUS-managed", account.getUsername());
    }

    public void updatePackageAndResetSession(PppoeAccount account, PppoePackage pppoePackage) {
        executeOnRouter(account, () -> {
            removeActiveSession(account);
        }, "update PPPoE package and reset session");
    }

    public void enablePppoeSecret(PppoeAccount account) {
        log.info("Skipping direct MikroTik PPPoE secret enable for {} because PPPoE is RADIUS-managed", account.getUsername());
    }

    public void disablePppoeSecret(PppoeAccount account) {
        log.info("Skipping direct MikroTik PPPoE secret disable for {} because PPPoE is RADIUS-managed", account.getUsername());
    }

    public void monitorSessions() {
    }

    private void removeActiveSession(PppoeAccount account) {
        int loopGuard = 0;
        while (true) {
            List<Map<String, String>> active = mikrotikClient.executeCommand("/ppp/active/print", "?name=" + account.getUsername());
            List<String> activeIds = active.stream()
                    .filter(row -> account.getUsername().equals(row.getOrDefault("name", row.get("=name"))))
                    .map(row -> row.getOrDefault(".id", row.get("=.id")))
                    .filter(id -> id != null && !id.isBlank())
                    .toList();
            if (activeIds.isEmpty()) {
                return;
            }
            if (activeIds.size() > 1) {
                log.error("Multiple active PPPoE sessions found for {}; removing all ids {}", account.getUsername(), activeIds);
            }
            activeIds.forEach(id -> mikrotikClient.executeCommand("/ppp/active/remove", "=.id=" + id));
            List<Map<String, String>> remaining = mikrotikClient.executeCommand("/ppp/active/print", "?name=" + account.getUsername());
            boolean stillActive = remaining.stream()
                    .anyMatch(row -> account.getUsername().equals(row.getOrDefault("name", row.get("=name"))));
            if (!stillActive) {
                return;
            }
            loopGuard++;
            log.error("PPPoE active session for {} still present after remove attempt {}", account.getUsername(), loopGuard);
            if (loopGuard >= 3) {
                throw new IllegalStateException("PPPoE active session for " + account.getUsername() + " still present after remove verification");
            }
        }
    }

    private void executeOnRouter(PppoeAccount account, RouterAction action, String actionName) {
        Optional<NetworkDevice> device = Optional.empty();
        if (account.getNetworkDeviceId() != null) {
            device = networkDeviceRepository.findById(account.getNetworkDeviceId());
        }
        if (device.isEmpty() && account.getRouterIp() != null) {
            device = networkDeviceRepository.findByIpAddress(account.getRouterIp());
        }

        if (device.isEmpty()) {
            log.warn("Skipping {} for PPPoE user {} because router {} is not registered as a NetworkDevice",
                    actionName, account.getUsername(), account.getRouterIp());
            return;
        }

        NetworkDevice router = device.get();
        if (router.getPassword() == null || router.getUsername() == null) {
            log.warn("Skipping {} for PPPoE user {} because MikroTik credentials are missing", actionName, account.getUsername());
            return;
        }

        try {
            boolean usingVpn = router.getVpnIp() != null && !router.getVpnIp().isBlank();
            String host = usingVpn ? router.getVpnIp() : router.getIpAddress();
            log.info("Using {} host {} for {} on PPPoE user {} (vpnIp={}, directIp={})",
                    usingVpn ? "VPN" : "direct IP", host, actionName, account.getUsername(), router.getVpnIp(), router.getIpAddress());
            mikrotikClient.connect(host, router.getPort() != null ? router.getPort() : 8728,
                    router.getUsername(), aesEncryptionUtil.decrypt(router.getPassword()));
            action.run();
            log.info("Completed {} for PPPoE user {} on {}", actionName, account.getUsername(), host);
        } catch (Exception ex) {
            log.warn("Failed to {} for PPPoE user {}. Router vpnIp={}, directIp={}, error={}",
                    actionName, account.getUsername(), router.getVpnIp(), router.getIpAddress(), ex.getMessage());
            throw ex;
        } finally {
            mikrotikClient.disconnect();
        }
    }

    @FunctionalInterface
    private interface RouterAction {
        void run();
    }
}
