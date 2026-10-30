package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.notification.staffalerts.RouterStaffAlerts;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlert;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertService;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertType;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RouterDownAdminAlertTest {

    private final TenantRunner tenantRunner = mock(TenantRunner.class);
    private final StaffAlertService staffAlerts = mock(StaffAlertService.class);
    private final RouterStaffAlerts routerAlerts = mock(RouterStaffAlerts.class);
    private final SmsService sms = mock(SmsService.class);
    private final OutageResponseService service = new OutageResponseService(mock(JdbcTemplate.class),
            mock(TransactionTemplate.class), tenantRunner, mock(HotspotSessionRepository.class),
            mock(HotspotSessionService.class), sms, staffAlerts, routerAlerts);

    @Test
    void theOutageRaisesOneStaffAlertInsteadOfTextingAdminsDirectly() {
        UUID outage = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        StaffAlert alert = new StaffAlert(StaffAlertType.ROUTER_DOWN, tenant, "router-down:" + outage, "Router down",
                "body", null, "sms", StaffAlert.Audience.platform());
        when(tenantRunner.tenantIdOf("CMP-ADRINOLD")).thenReturn(tenant);
        when(routerAlerts.down(outage, tenant, 10)).thenReturn(alert);
        ReflectionTestUtils.setField(service, "smsAfterMinutes", 10);

        service.alertStaff(outage, "CMP-ADRINOLD");

        verify(staffAlerts).raise(alert);
        verifyNoInteractions(sms);
    }

    @Test
    void anOutageThatCannotBeReadRaisesNothing() {
        when(routerAlerts.down(any(), any(), anyInt())).thenReturn(null);

        service.alertStaff(UUID.randomUUID(), "CMP-ADRINOLD");

        verify(staffAlerts, never()).raise(any());
    }
}
