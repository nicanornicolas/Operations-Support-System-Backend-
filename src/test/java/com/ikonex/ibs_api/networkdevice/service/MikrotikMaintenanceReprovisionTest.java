package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MikrotikMaintenanceReprovisionTest {

    @Test
    void reprovisionGivesCustomerPortsSplitHorizonAndKeepsTheRadiusSecret() throws Exception {
        MikrotikClient client = mock(MikrotikClient.class);
        when(client.executeCommand(anyString(), any(String[].class))).thenReturn(List.of());
        MikrotikMaintenanceActionService service = new MikrotikMaintenanceActionService(client);
        ReflectionTestUtils.setField(service, "radiusSecret", "secret-under-test");
        for (String field : new String[]{"controllerTunnelIp", "tunnelCidr"}) {
            if (ReflectionTestUtils.getField(service, field) == null) {
                ReflectionTestUtils.setField(service, field, field.equals("tunnelCidr") ? "10.8.0.0/16" : "10.8.0.1");
            }
        }

        service.reprovision();

        ArgumentCaptor<String> params = ArgumentCaptor.forClass(String.class);
        verify(client, atLeastOnce()).executeCommand(eq("/system/script/add"), params.capture(), params.capture());
        String source = params.getAllValues().stream().filter(p -> p.startsWith("=source=")).findFirst().orElseThrow();
        assertTrue(source.contains("/interface bridge port set [find where bridge=\"bridge-subscribers\"] horizon=1"));
        assertTrue(source.contains("secret=\"secret-under-test\""));
        // a stuck RADIUS entry is switched off and on now, and again a minute after every restart
        assertTrue(source.contains("/radius disable [find where address=\"10.8.0.1\"]; :delay 2s; /radius enable"));
        assertTrue(source.contains("name=\"ibs-radius-rearm\" start-time=startup"));
        // existing routers get the 30-minute hotspot keepalive, guarded for routers without a hotspot menu
        assertTrue(source.contains("[:parse \"/ip hotspot user profile set [find] idle-timeout=none keepalive-timeout=30m\"]"));
        // hotspot logout reasons stay in the log; the API sign-ins do not
        assertTrue(source.contains("topics=info,!account,!hotspot"));
        assertTrue(source.contains("/system logging add topics=hotspot action=memory"));
        // time servers by address: a name looked up during a restart can come back wrong
        assertTrue(source.contains(":do { /system ntp client servers add address=162.159.200.1 } on-error={}\n"
                + ":do { /system ntp client servers add address=162.159.200.123 } on-error={}"));
        assertTrue(source.contains("on-error={}\n/system clock set time-zone-name=\"Africa/Nairobi\""));
        assertTrue(source.contains("on-event=\":delay 60s; /radius disable [find where address=\\\"10.8.0.1\\\"]"));
    }
}
