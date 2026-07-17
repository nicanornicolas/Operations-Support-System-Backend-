package com.ikonex.ibs_api.customer.service;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class CustomerDeviceMabEvalTest {

    @Test
    void mabImplementationKeepsRadiusContractAndWarningTraceDocumented() throws Exception {
        String service = Files.readString(Path.of("src/main/java/com/ikonex/ibs_api/customer/service/CustomerDeviceService.java"));
        String docs = Files.readString(Path.of("docs/customer-devices-mab.md"));
        String security = Files.readString(Path.of("src/main/java/com/ikonex/ibs_api/config/SecurityConfig.java"));

        assertTrue(service.contains("Cleartext-Password"));
        assertTrue(service.contains("Mikrotik-Rate-Limit"));
        assertTrue(service.contains("downloadSpeed + \"M/\" + uploadSpeed + \"M\""));
        assertTrue(service.contains("locally administered"));
        assertTrue(docs.contains("FreeRADIUS MAB configuration"));
        assertTrue(docs.contains("XX:XX:XX:XX:XX:XX"));
        assertTrue(security.contains(".requestMatchers(\"/api/v1/customer-devices/**\")"));
        assertTrue(security.contains("\"CUSTOMER\""));
    }
}
