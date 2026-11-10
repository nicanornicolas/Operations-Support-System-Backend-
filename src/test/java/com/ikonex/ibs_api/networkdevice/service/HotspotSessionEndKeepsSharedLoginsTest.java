package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * "Voucher void while still in session": a phone that bought twice (the first purchase slow to
 * connect) lost its second, paid package when the first one ended, because the end of a package
 * deleted the device's MAC login and signed the device out of the router.
 */
class HotspotSessionEndKeepsSharedLoginsTest {

    private static final String MAC = "D6:A7:59:80:E4:72";
    private static final String PHONE = "254180148801";

    private final HotspotSessionRepository sessions = mock(HotspotSessionRepository.class);
    private final HotspotRadiusService radius = mock(HotspotRadiusService.class);

    private HotspotSessionService service() throws Exception {
        Constructor<?> constructor = Arrays.stream(HotspotSessionService.class.getConstructors())
                .max((a, b) -> Integer.compare(a.getParameterCount(), b.getParameterCount()))
                .orElseThrow();
        Object[] args = Arrays.stream(constructor.getParameterTypes())
                .map(type -> type == HotspotSessionRepository.class ? sessions
                        : type == HotspotRadiusService.class ? radius
                        : mock(type))
                .toArray();
        return (HotspotSessionService) constructor.newInstance(args);
    }

    private static HotspotSession session(long id, String voucher, LocalDateTime expiresAt) {
        HotspotSession session = new HotspotSession();
        session.setId(id);
        session.setVoucherCode(voucher);
        session.setMacAddress(MAC);
        session.setClientPhone(PHONE);
        session.setPayerPhone(PHONE);
        session.setCompanyId("CMP-BST-002");
        session.setSessionStatus("ACTIVE");
        session.setExpiresAt(expiresAt);
        return session;
    }

    @Test
    void theFirstPackageEndingLeavesTheSecondPaidPackageSignedIn() throws Exception {
        HotspotSession first = session(1L, "F5C8B8B5", BusinessTime.nowEat().minusMinutes(1));
        HotspotSession second = session(2L, "F387CA7F", BusinessTime.nowEat().plusMinutes(50));
        when(sessions.findFirstByMacAddressAndSessionStatusAndExpiresAtAfterOrderByExpiresAtDesc(eq(MAC), eq("ACTIVE"), any()))
                .thenReturn(Optional.of(second));
        when(sessions.existsByClientPhoneAndSessionStatusAndExpiresAtAfterAndIdNot(eq(PHONE), eq("ACTIVE"), any(), eq(1L)))
                .thenReturn(true);

        service().expireSession(first, BusinessTime.nowEat());

        // only the first package's own voucher login goes; the device and phone logins stay
        verify(radius).deleteHotspotUser(eq("F5C8B8B5"), isNull(), isNull());
        // and the device's login is rewritten with the second package's end time
        verify(radius).createHotspotUsersBatch(any());
    }

    @Test
    void aDevicesOnlyPackageEndingRemovesAllItsLogins() throws Exception {
        HotspotSession only = session(1L, "F5C8B8B5", BusinessTime.nowEat().minusMinutes(1));
        when(sessions.findFirstByMacAddressAndSessionStatusAndExpiresAtAfterOrderByExpiresAtDesc(eq(MAC), eq("ACTIVE"), any()))
                .thenReturn(Optional.empty());
        when(sessions.existsByClientPhoneAndSessionStatusAndExpiresAtAfterAndIdNot(any(), any(), any(), anyLong()))
                .thenReturn(false);

        service().expireSession(only, BusinessTime.nowEat());

        verify(radius).deleteHotspotUser("F5C8B8B5", MAC, PHONE);
        verify(radius, never()).createHotspotUsersBatch(any());
    }
}
