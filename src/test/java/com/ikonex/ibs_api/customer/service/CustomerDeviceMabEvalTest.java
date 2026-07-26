package com.ikonex.ibs_api.customer.service;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class CustomerDeviceMabEvalTest {

    @Test
    void mabImplementationKeepsRadiusContractAndWarningTraceDocumented() throws Exception {
        String service = Files.readString(Path.of("src/main/java/com/ikonex/ibs_api/customer/service/CustomerDeviceService.java"));
        String controller = Files.readString(Path.of("src/main/java/com/ikonex/ibs_api/customer/controller/CustomerDeviceController.java"));
        String notificationProviderController = Files.readString(Path.of("src/main/java/com/ikonex/ibs_api/notification/controller/NotificationProviderController.java"));
        String docs = Files.readString(Path.of("docs/customer-devices-mab.md"));
        String security = Files.readString(Path.of("src/main/java/com/ikonex/ibs_api/config/SecurityConfig.java"));

        assertTrue(service.contains("Cleartext-Password"));
        assertTrue(service.contains("Mikrotik-Rate-Limit"));
        assertTrue(service.contains("downloadSpeed + \"M/\" + uploadSpeed + \"M\""));
        assertTrue(service.contains("locally administered"));
        assertTrue(docs.contains("FreeRADIUS MAB configuration"));
        assertTrue(docs.contains("XX:XX:XX:XX:XX:XX"));
        assertTrue(docs.contains("POST /api/v1/customer-devices"));
        assertTrue(docs.contains("GET /api/v1/customer-devices/customer/{customerIdxno}"));
        assertTrue(docs.contains("DELETE /api/v1/customer-devices/{deviceIdxno}"));
        assertTrue(docs.contains("201 Created"));
        assertTrue(controller.contains("@Tag(name = \"Customer Devices\""));
        assertTrue(controller.contains("@Operation("));
        assertTrue(security.contains(".requestMatchers(\"/api/v1/customer-devices/**\")"));
        assertTrue(security.contains("\"CUSTOMER\""));
        assertTrue(!notificationProviderController.contains("test-sms"));
        assertTrue(!notificationProviderController.contains("testSms"));
    }
}
