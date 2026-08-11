package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class HotspotCorsCoverageValidator {

    private final NetworkDeviceRepository networkDeviceRepository;

    @EventListener(ApplicationReadyEvent.class)
    public void warnOnUncoveredHotspotSubnets() {
        var patterns = SecurityConfig.HOTSPOT_ALLOWED_ORIGIN_PATTERNS;

        try {
            networkDeviceRepository.findByActiveTrue().stream()
                    .map(device -> device.getHotspotSubnet())
                    .filter(subnet -> subnet != null && !subnet.isBlank())
                    .filter(subnet -> !isSubnetCovered(subnet, patterns))
                    .forEach(subnet -> log.warn("[CORS] Hotspot subnet {} is not covered by allowedOriginPatterns {}", subnet, patterns));
        } catch (RuntimeException ex) {
            log.debug("[CORS] Skipping hotspot subnet CORS coverage check: {}", ex.getMessage());
        }
    }

    private boolean isSubnetCovered(String subnet, java.util.List<String> patterns) {
        String firstOctet = subnet.split("\\.")[0];
        if ("10".equals(firstOctet)) {
            return patterns.stream().anyMatch(pattern -> pattern.contains("10.*") || pattern.contains("10."));
        }
        if ("192".equals(firstOctet)) {
            return patterns.stream().anyMatch(pattern -> pattern.contains("192.168."));
        }
        if ("172".equals(firstOctet)) {
            return patterns.stream().anyMatch(pattern -> pattern.contains("172."));
        }
        if ("169".equals(firstOctet)) {
            return patterns.stream().anyMatch(pattern -> pattern.contains("169.254."));
        }
        return true;
    }
}
