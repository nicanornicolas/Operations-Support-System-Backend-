package com.ikonex.ibs_api.domain.entitlement.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.reconciliation.event.PaymentSettledEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EntitlementServiceTest {

    @Mock
    private ServiceEntitlementRepository entitlementRepository;

    @Mock
    private ExpiryCalculator expiryCalculator;

    @InjectMocks
    private EntitlementService entitlementService;

    private PaymentSettledEvent event;
    private UUID serviceOrderId;
    private UUID companyId;

    @BeforeEach
    void setUp() {
        serviceOrderId = UUID.randomUUID();
        companyId = UUID.randomUUID();

        event = PaymentSettledEvent.builder()
                .serviceOrderId(serviceOrderId)
                .orderNumber("ORD-001")
                .customerId(12345L)
                .packageId(100L)
                .serviceType(ServiceType.HOTSPOT)
                .companyId(companyId)
                .routerId(1L)
                .stationId(10L)
                .settledAt(LocalDateTime.now())
                .macAddress("AA:BB:CC:DD:EE:FF")
                .ipAddress("192.168.1.100")
                .build();

        when(expiryCalculator.calculateHotspotExpiry(100L))
                .thenReturn(LocalDateTime.now().plusHours(24));
    }

    @Test
    void createEntitlementFromPayment_shouldCreateEntitlementWithCorrectFields() {
        ServiceEntitlement savedEntitlement = ServiceEntitlement.builder()
                .id(UUID.randomUUID())
                .entitlementCode("ENT-HOTSPOT-20260819-ABC123")
                .customerId(12345L)
                .serviceOrderId(serviceOrderId)
                .packageId(100L)
                .serviceType(ServiceType.HOTSPOT)
                .status(EntitlementStatus.AUTHORIZED)
                .companyId(companyId)
                .build();
        when(entitlementRepository.save(any(ServiceEntitlement.class))).thenReturn(savedEntitlement);

        ServiceEntitlement result = entitlementService.createEntitlementFromPayment(
                event, "AA:BB:CC:DD:EE:FF", "192.168.1.100", "PHONE");

        assertNotNull(result);
        assertEquals(EntitlementStatus.AUTHORIZED, result.getStatus());
        assertEquals(12345L, result.getCustomerId());
        assertEquals(serviceOrderId, result.getServiceOrderId());
        assertEquals(ServiceType.HOTSPOT, result.getServiceType());
    }

    @Test
    void createEntitlementFromPayment_shouldUseDefaultDeviceClassWhenNull() {
        when(entitlementRepository.save(any(ServiceEntitlement.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ServiceEntitlement result = entitlementService.createEntitlementFromPayment(
                event, "AA:BB:CC:DD:EE:FF", "192.168.1.100", null);

        assertEquals("PHONE", result.getDeviceClass());
    }

    @Test
    void createEntitlementFromPayment_shouldPopulateMacAndIpFromEvent() {
        when(entitlementRepository.save(any(ServiceEntitlement.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ServiceEntitlement result = entitlementService.createEntitlementFromPayment(
                event, "AA:BB:CC:DD:EE:FF", "192.168.1.100", "PHONE");

        assertEquals("AA:BB:CC:DD:EE:FF", result.getMacAddress());
        assertEquals("192.168.1.100", result.getIpAddress());
    }

    @Test
    void createEntitlementFromPayment_shouldGenerateUniqueEntitlementCode() {
        when(entitlementRepository.save(any(ServiceEntitlement.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ServiceEntitlement result1 = entitlementService.createEntitlementFromPayment(
                event, "AA:BB:CC:DD:EE:FF", "192.168.1.100", "PHONE");

        ServiceEntitlement result2 = entitlementService.createEntitlementFromPayment(
                event, "AA:BB:CC:DD:EE:FF", "192.168.1.100", "PHONE");

        assertNotNull(result1.getEntitlementCode());
        assertNotNull(result2.getEntitlementCode());
        assertNotEquals(result1.getEntitlementCode(), result2.getEntitlementCode());
    }
}
