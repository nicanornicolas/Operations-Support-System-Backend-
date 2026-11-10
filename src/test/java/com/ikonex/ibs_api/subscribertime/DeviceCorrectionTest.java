package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.CustomerDevice;
import com.ikonex.ibs_api.customer.enums.CustomerDeviceStatus;
import com.ikonex.ibs_api.customer.repository.CustomerDeviceRepository;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Admin and management correct the device a package was tied to by mistake (2026-11-10). */
class DeviceCorrectionTest {

    private static <T> T build(Class<T> type, Object... given) throws Exception {
        Constructor<?> constructor = Arrays.stream(type.getConstructors())
                .max((a, b) -> Integer.compare(a.getParameterCount(), b.getParameterCount()))
                .orElseThrow();
        Object[] args = Arrays.stream(constructor.getParameterTypes())
                .map(param -> Arrays.stream(given).filter(param::isInstance).findFirst().orElseGet(() -> mock(param)))
                .toArray();
        return type.cast(constructor.newInstance(args));
    }

    // ── hotspot ──────────────────────────────────────────────────────────

    private final HotspotSessionRepository sessions = mock(HotspotSessionRepository.class);
    private final HotspotRadiusService radius = mock(HotspotRadiusService.class);

    private static HotspotSession running() {
        HotspotSession session = new HotspotSession();
        session.setId(32601L);
        session.setVoucherCode("F5C8B8B5");
        session.setMacAddress("D6:A7:59:80:E4:72");
        session.setClientPhone("254180148801");
        session.setPayerPhone("254180148801");
        session.setCompanyId("CMP-BST-002");
        session.setSessionStatus("ACTIVE");
        session.setConcurrentUserLimit(1);
        session.setExpiresAt(BusinessTime.nowEat().plusHours(2));
        return session;
    }

    @Test
    void aWrongHotspotDeviceIsReplacedByTheRightOne() throws Exception {
        HotspotSession session = running();
        build(HotspotSessionService.class, sessions, radius).correctDevice(session, "2A:11:3C:44:55:66");

        assertThat(session.getMacAddress()).isEqualTo("2A:11:3C:44:55:66");
        verify(radius).deleteHotspotUser(isNull(), eq("D6:A7:59:80:E4:72"), isNull()); // the wrong device's login
        verify(radius).createHotspotUsersBatch(any());                                // the right one's
    }

    @Test
    void removingTheDeviceLeavesThePackageForItsCodeToBind() throws Exception {
        HotspotSession session = running();
        build(HotspotSessionService.class, sessions, radius).correctDevice(session, null);

        // unbound, as a minted voucher is: entering the code on the right device binds it there
        assertThat(session.getMacAddress()).isEqualTo("F5C8B8B5");
        verify(radius).deleteHotspotUser(isNull(), eq("D6:A7:59:80:E4:72"), isNull());
    }

    // ── TV ───────────────────────────────────────────────────────────────

    private final ServiceEntitlementRepository entitlements = mock(ServiceEntitlementRepository.class);
    private final CustomerDeviceRepository devices = mock(CustomerDeviceRepository.class);
    private final TvProvisioningService tvProvisioning = mock(TvProvisioningService.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    private TvCustomerTimeService tv() throws Exception {
        TvCustomerTimeService service = build(TvCustomerTimeService.class, entitlements, devices, tvProvisioning, jdbc);
        // get() after the change reads the row back
        SubscriberTimeDtos.TvCustomerTime row = emptyRow();
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any(), any())).thenReturn(List.of(row));
        return service;
    }

    private static Object emptyValue(Class<?> type) {
        if (type == boolean.class) return Boolean.FALSE;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0d;
        return null;
    }

    /** A TvCustomerTime with every field empty (records cannot be mocked). */
    private static SubscriberTimeDtos.TvCustomerTime emptyRow() throws Exception {
        var components = SubscriberTimeDtos.TvCustomerTime.class.getRecordComponents();
        Class<?>[] types = Arrays.stream(components).map(c -> c.getType()).toArray(Class[]::new);
        Object[] values = Arrays.stream(types).map(DeviceCorrectionTest::emptyValue).toArray();
        return SubscriberTimeDtos.TvCustomerTime.class.getDeclaredConstructor(types).newInstance(values);
    }

    private ServiceEntitlement tvAccess(UUID id) {
        ServiceEntitlement e = new ServiceEntitlement();
        e.setId(id);
        e.setServiceType(ServiceType.TV);
        e.setStatus(EntitlementStatus.ACTIVE);
        e.setMacAddress("AA:BB:CC:00:00:01");
        e.setRouterId(74L);
        e.setPackageId(12L);
        when(entitlements.findById(id)).thenReturn(Optional.of(e));
        return e;
    }

    @Test
    void aWrongTvAddressLosesItsLoginAndTheRightOneGetsIt() throws Exception {
        UUID id = UUID.randomUUID();
        ServiceEntitlement e = tvAccess(id);
        CustomerDevice wrong = new CustomerDevice();
        wrong.setCustomerIdxno(501L);
        wrong.setDeviceName("Living room TV");
        wrong.setStatus(CustomerDeviceStatus.ACTIVE);
        when(devices.findInBoundCompany("AA:BB:CC:00:00:01")).thenReturn(Optional.of(wrong));
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(0);

        tv().changeDevice(id, "aa-bb-cc-00-00-02", "Paid with the phone's address picked");

        assertThat(e.getMacAddress()).isEqualTo("AA:BB:CC:00:00:02");
        assertThat(wrong.getStatus()).isEqualTo(CustomerDeviceStatus.DISABLED);
        verify(jdbc).update("DELETE FROM radcheck WHERE username = ?", "AA:BB:CC:00:00:01");
        verify(tvProvisioning).restoreMacLogin(501L, "AA:BB:CC:00:00:02", 12L, "Living room TV");
    }

    @Test
    void anAddressAnotherTvUsesIsRefused() throws Exception {
        UUID id = UUID.randomUUID();
        tvAccess(id);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(1);

        TvCustomerTimeService service = tv();
        assertThatThrownBy(() -> service.changeDevice(id, "AA:BB:CC:00:00:02", "wrong TV"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Another TV");
        verify(tvProvisioning, never()).restoreMacLogin(any(), anyString(), any(), any());
    }
}
