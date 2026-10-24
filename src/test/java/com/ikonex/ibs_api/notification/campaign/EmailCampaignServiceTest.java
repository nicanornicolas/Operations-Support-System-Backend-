package com.ikonex.ibs_api.notification.campaign;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.notification.service.SenderIdentityService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EmailCampaignServiceTest {

    @Test
    void placeholdersAreFilledPerRecipient() {
        assertEquals("Hi Ruth Koech, from Bedak", EmailCampaignService.personalise(
                "Hi {{customer_name}}, from {{company_name}}", "Ruth Koech", "Ruth", "Bedak"));
        assertEquals("Hello Ruth", EmailCampaignService.personalise("Hello {{first_name}}", "Ruth Koech", "Ruth", "Bedak"));
        assertEquals("Hi Customer", EmailCampaignService.personalise("Hi {{customer_name}}", null, null, "Bedak"));
    }

    @Test
    void emptySenderSettingsLeaveNotifyHubDefaults() {
        assertNull(new SenderIdentityService.Identity(null, "Bedak", null, null).emailFrom());
        assertEquals("care@bedak.example",
                new SenderIdentityService.Identity(null, null, "care@bedak.example", null).emailFrom());
        assertEquals("Bedak Internet <care@bedak.example>",
                new SenderIdentityService.Identity(null, "Bedak Internet", "care@bedak.example", null).emailFrom());
    }

    @Test
    void anSmsSenderIdOutsideTheProvidersRulesIsRefused() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        SenderIdentityService service = new SenderIdentityService(jdbc);
        UUID tenant = UUID.randomUUID();
        assertThrows(ApiException.class, () -> service.update(tenant,
                new SenderIdentityService.Identity("BEDAK-INTERNET-LTD", null, null, null)));
        assertThrows(ApiException.class, () -> service.update(tenant,
                new SenderIdentityService.Identity("AB", null, null, null)));
        assertThrows(ApiException.class, () -> service.update(tenant,
                new SenderIdentityService.Identity(null, null, "not-an-address", null)));
    }
}
