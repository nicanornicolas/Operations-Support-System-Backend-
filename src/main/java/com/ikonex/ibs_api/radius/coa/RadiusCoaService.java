package com.ikonex.ibs_api.radius.coa;

import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class RadiusCoaService {
    private final RadiusCoaClient client = new RadiusCoaClient();

    @Value("${radius.coa.enabled:true}")
    private boolean enabled;

    @Value("${radius.coa.default-secret:${RADIUS_COA_DEFAULT_SECRET:testing123}}")
    private String defaultSecret;

    @Value("${radius.coa.port:${RADIUS_COA_PORT:3799}}")
    private int port;

    public CoaResult disconnectSession(String username, String nasIp, String nasSecret) {
        if (!enabled) {
            log.warn("CoA disabled. Skipping disconnect for username={} nasIp={}", username, nasIp);
            return CoaResult.ERROR;
        }
        String secret = resolveSecret(nasSecret, null);
        log.info("CoA disconnect attempt username={} nasIp={}", username, nasIp);
        return client.disconnect(username, nasIp, secret, port);
    }

    public CoaResult disconnectSessionByNetworkDevice(String username, NetworkDevice networkDevice) {
        if (networkDevice == null) {
            return CoaResult.ERROR;
        }
        return disconnectSession(username, networkDevice.getIpAddress(), resolveSecret(null, networkDevice));
    }

    public CoaResult updateRateLimit(String username, String nasIp, String nasSecret, String rateLimit) {
        if (!enabled) {
            log.warn("CoA disabled. Skipping rate-limit update for username={} nasIp={}", username, nasIp);
            return CoaResult.ERROR;
        }
        log.info("CoA rate-limit update attempt username={} nasIp={}", username, nasIp);
        return client.changeRateLimit(username, nasIp, resolveSecret(nasSecret, null), rateLimit, port);
    }

    private String resolveSecret(String paramSecret, NetworkDevice networkDevice) {
        if (paramSecret != null && !paramSecret.isBlank()) {
            return paramSecret;
        }
        if (networkDevice != null && networkDevice.getCoaSecret() != null && !networkDevice.getCoaSecret().isBlank()) {
            return networkDevice.getCoaSecret();
        }
        return defaultSecret;
    }
}
