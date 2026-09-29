package com.ikonex.ibs_api.networkdiscovery.service;

import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkCredential;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkCredentialRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * RouterOS API login for a {@code network_routers} row. Routers finalized through
 * discovery carry a {@code network_credentials} row; routers onboarded via VPN/ZTP
 * store the login on the router row itself (the credentials the telemetry worker uses).
 */
@Component
@RequiredArgsConstructor
public class RouterApiLoginResolver {

    public record ApiLogin(String host, int port, String username, String password) {}

    private final NetworkCredentialRepository networkCredentialRepository;
    private final AesEncryptionUtil aesEncryptionUtil;

    public boolean hasLogin(NetworkRouter router) {
        return router.getCredentialId() != null || hasInlineLogin(router);
    }

    public Optional<ApiLogin> resolve(NetworkRouter router) {
        String host = connectHost(router);
        if (router.getCredentialId() != null) {
            NetworkCredential credential = networkCredentialRepository.findById(router.getCredentialId()).orElse(null);
            if (credential != null && credential.getPasswordEncrypted() != null) {
                return Optional.of(new ApiLogin(
                        host,
                        credential.getApiPort() != null ? credential.getApiPort() : 8728,
                        credential.getUsername(),
                        aesEncryptionUtil.decrypt(credential.getPasswordEncrypted())));
            }
        }
        if (hasInlineLogin(router)) {
            return Optional.of(new ApiLogin(
                    host,
                    router.getApiPort() != null ? router.getApiPort() : 8728,
                    router.getRouterUsername(),
                    aesEncryptionUtil.decrypt(router.getRouterPassword())));
        }
        return Optional.empty();
    }

    /**
     * Production routers behind CG-NAT are unreachable on their public ipAddress —
     * the WireGuard overlay (vpn_ip) is the primary path, falling back to ipAddress
     * for legacy rows without a tunnel IP.
     */
    public static String connectHost(NetworkRouter router) {
        String vpnIp = router.getVpnIp();
        if (vpnIp != null) {
            String trimmed = vpnIp.trim();
            int slash = trimmed.indexOf('/');
            String host = slash > 0 ? trimmed.substring(0, slash) : trimmed;
            if (!host.isBlank()) return host;
        }
        return router.getIpAddress();
    }

    private static boolean hasInlineLogin(NetworkRouter router) {
        return router.getRouterUsername() != null && !router.getRouterUsername().isBlank()
                && router.getRouterPassword() != null && !router.getRouterPassword().isBlank();
    }
}
