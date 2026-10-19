package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.CustomerDevice;
import com.ikonex.ibs_api.customer.enums.CustomerDeviceStatus;
import com.ikonex.ibs_api.customer.repository.CustomerDeviceRepository;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.entitlement.service.ExpiryCalculator;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import com.ikonex.ibs_api.radius.coa.RadiusCoaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TvCustomerTimeServiceTest {

    private static final String MAC = "D8:74:EF:B3:0B:09";

    private ServiceEntitlementRepository entitlements;
    private CustomerDeviceRepository devices;
    private TvProvisioningService provisioning;
    private JdbcTemplate jdbc;
    private TvCustomerTimeService service;
    private ServiceEntitlement tv;
    private final UUID id = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        entitlements = mock(ServiceEntitlementRepository.class);
        devices = mock(CustomerDeviceRepository.class);
        provisioning = mock(TvProvisioningService.class);
        jdbc = mock(JdbcTemplate.class);
        ExpiryCalculator expiry = mock(ExpiryCalculator.class);
        // a 30-day package: pausable up to 5 times
        when(expiry.calculateHotspotExpiryFrom(eq(64L), any())).thenAnswer(a -> ((LocalDateTime) a.getArgument(1)).plusDays(30));
        TimeAdjustmentRules rules = new TimeAdjustmentRules();
        ReflectionTestUtils.setField(rules, "staffMaxMinutes", 1440L);
        service = new TvCustomerTimeService(entitlements, devices, mock(NetworkDeviceRepository.class), provisioning,
                mock(HotspotSessionService.class), mock(RadiusCoaService.class), expiry, mock(RouterScopeGuard.class),
                rules, jdbc);

        tv = ServiceEntitlement.builder().id(id).serviceType(ServiceType.TV).macAddress(MAC).packageId(64L)
                .routerId(64L).status(EntitlementStatus.ACTIVE).expiresAt(BusinessTime.nowEat().plusDays(10)).build();
        when(entitlements.findById(id)).thenReturn(Optional.of(tv));
        // the row read back after each change is a SQL view, tested on the database; not here
        service = org.mockito.Mockito.spy(service);
        doReturn(null).when(service).get(id);
    }

    @Test
    void addingTimeMovesTheExpiryOfARunningTv() {
        LocalDateTime before = tv.getExpiresAt();
        service.addTime(id, 1440L, "Router was down");
        assertEquals(before.plusDays(1), tv.getExpiresAt());
    }

    @Test
    void pauseStopsTheClockRemovesTheLoginAndResumeGivesTheTimeBack() {
        CustomerDevice device = CustomerDevice.builder().customerIdxno(912L).macAddress(MAC).deviceName("Smart TV")
                .status(CustomerDeviceStatus.ACTIVE).build();
        when(devices.findInBoundCompany(MAC)).thenReturn(Optional.of(device));

        service.pause(id, "Customer travelling");
        assertEquals(EntitlementStatus.SUSPENDED, tv.getStatus());
        assertTrue(tv.getPausedRemainingSeconds() > 9 * 86_400L);
        assertEquals(1, tv.getPauseCount());
        assertEquals(CustomerDeviceStatus.DISABLED, device.getStatus());
        verify(jdbc).update("DELETE FROM radcheck WHERE username = ?", MAC);

        service.addTime(id, 60L, "Goodwill");
        long left = tv.getPausedRemainingSeconds();

        service.resume(id);
        assertEquals(EntitlementStatus.ACTIVE, tv.getStatus());
        assertNull(tv.getPausedRemainingSeconds());
        assertTrue(tv.getExpiresAt().isAfter(BusinessTime.nowEat().plusSeconds(left - 5)));
        verify(provisioning).restoreMacLogin(912L, MAC, 64L, "Smart TV");
    }

    @Test
    void anEndedTvCannotBeGivenTime() {
        tv.setStatus(EntitlementStatus.EXPIRED);
        assertThrows(ApiException.class, () -> service.addTime(id, 60L, "late"));
        verify(provisioning, never()).restoreMacLogin(anyLong(), anyString(), anyLong(), anyString());
    }
}
