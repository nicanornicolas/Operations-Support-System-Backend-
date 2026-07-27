package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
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
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;

    public void disconnectUser(String username) {
        log.info("Disconnect requested for PPPoE user {}", username);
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
        List<Map<String, String>> active = mikrotikClient.executeCommand("/ppp/active/print", "?name=" + account.getUsername());
        active.stream()
                .filter(row -> row.containsKey(".id"))
                .forEach(row -> mikrotikClient.executeCommand("/ppp/active/remove", "=.id=" + row.get(".id")));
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
            String host = router.getVpnIp() != null && !router.getVpnIp().isBlank() ? router.getVpnIp() : router.getIpAddress();
            mikrotikClient.connect(host, router.getPort() != null ? router.getPort() : 8728,
                    router.getUsername(), aesEncryptionUtil.decrypt(router.getPassword()));
            action.run();
            log.info("Completed {} for PPPoE user {} on {}", actionName, account.getUsername(), host);
        } catch (Exception ex) {
            log.warn("Failed to {} for PPPoE user {}: {}", actionName, account.getUsername(), ex.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    @FunctionalInterface
    private interface RouterAction {
        void run();
    }
}
