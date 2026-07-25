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
        executeOnRouter(account, () -> upsertSecret(account, plainPassword, pppoePackage, false), "provision PPPoE secret");
    }

    public void updatePackageAndResetSession(PppoeAccount account, PppoePackage pppoePackage) {
        executeOnRouter(account, () -> {
            upsertSecret(account, null, pppoePackage, false);
            removeActiveSession(account);
        }, "update PPPoE package and reset session");
    }

    public void enablePppoeSecret(PppoeAccount account) {
        executeOnRouter(account, () -> setSecretDisabled(account, false), "enable PPPoE secret");
    }

    public void disablePppoeSecret(PppoeAccount account) {
        executeOnRouter(account, () -> setSecretDisabled(account, true), "disable PPPoE secret");
    }

    public void monitorSessions() {
    }

    private void upsertSecret(PppoeAccount account, String plainPassword, PppoePackage pppoePackage, boolean disabled) {
        Optional<String> existingId = findSecretId(account.getUsername());
        String rateLimit = pppoePackage != null ? pppoePackage.getMikrotikRateLimit() : null;

        if (existingId.isPresent()) {
            if (plainPassword != null) {
                mikrotikClient.executeCommand("/ppp/secret/set", "=.id=" + existingId.get(), "=password=" + plainPassword);
            }
            if (rateLimit != null && !rateLimit.isBlank()) {
                mikrotikClient.executeCommand("/ppp/secret/set", "=.id=" + existingId.get(), "=rate-limit=" + rateLimit);
            }
            mikrotikClient.executeCommand("/ppp/secret/set", "=.id=" + existingId.get(), "=disabled=" + (disabled ? "yes" : "no"));
            return;
        }

        mikrotikClient.executeCommand(
                "/ppp/secret/add",
                "=name=" + account.getUsername(),
                "=password=" + (plainPassword != null ? plainPassword : ""),
                "=service=pppoe",
                "=disabled=" + (disabled ? "yes" : "no"),
                "=comment=IBS PPPoE account " + account.getId(),
                rateLimit != null && !rateLimit.isBlank() ? "=rate-limit=" + rateLimit : "=profile=default"
        );
    }

    private void setSecretDisabled(PppoeAccount account, boolean disabled) {
        findSecretId(account.getUsername()).ifPresent(id ->
                mikrotikClient.executeCommand("/ppp/secret/set", "=.id=" + id, "=disabled=" + (disabled ? "yes" : "no")));
    }

    private void removeActiveSession(PppoeAccount account) {
        List<Map<String, String>> active = mikrotikClient.executeCommand("/ppp/active/print", "?name=" + account.getUsername());
        active.stream()
                .filter(row -> row.containsKey(".id"))
                .forEach(row -> mikrotikClient.executeCommand("/ppp/active/remove", "=.id=" + row.get(".id")));
    }

    private Optional<String> findSecretId(String username) {
        return mikrotikClient.executeCommand("/ppp/secret/print", "?name=" + username).stream()
                .filter(row -> row.containsKey(".id"))
                .map(row -> row.get(".id"))
                .findFirst();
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
