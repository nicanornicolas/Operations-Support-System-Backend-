package com.ikonex.ibs_api.notification.audience;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SmsNoticeServiceTest {

    private static final UUID TENANT = UUID.randomUUID();

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final NetworkAudienceService audience = mock(NetworkAudienceService.class);
    private final ScopedQueryService scope = mock(ScopedQueryService.class);
    private final TenantRunner tenants = mock(TenantRunner.class);
    private final SmsNoticeService service = new SmsNoticeService(jdbc, audience, scope, tenants, new ObjectMapper());

    private static NetworkAudienceService.Person person(String key, String kind, String phone) {
        return new NetworkAudienceService.Person(key, kind, key.startsWith("U:") ? Long.valueOf(key.substring(2)) : null,
                "n", phone, null, 54L, "R54", 3L, "WESTGATE", 3L, "MWAIMA", 1L, "MOMBASA", null);
    }

    @BeforeEach
    void setUp() {
        when(scope.resolveEffectiveCompanyScope(null)).thenReturn("CMP-ADR-001");
        when(tenants.tenantIdOf("CMP-ADR-001")).thenReturn(TENANT);
        when(jdbc.queryForObject(contains("INSERT INTO sms_campaigns"), eq(Long.class), any(Object[].class))).thenReturn(7L);
    }

    @Test
    void onlySelectedPeopleWhoAreInTheScopeAreTexted() {
        AudienceScope chosen = new AudienceScope(List.of(), List.of(), List.of(), List.of(54L), Set.of(), null);
        when(audience.people(eq(TENANT), any())).thenReturn(List.of(
                person("U:39", "PPPOE", "254711000001"),
                person("P:254728085834", "HOTSPOT", "254728085834"),
                person("U:40", "PPPOE", "254711000009"),
                person("U:41", "ACCOUNT", null)));
        when(jdbc.update(contains("INSERT INTO sms_messages"), any(Object[].class))).thenReturn(2);

        SmsNoticeService.SendResult result = service.send(new SmsNoticeService.SendRequest(chosen,
                List.of("U:39", "P:254728085834", "P:254700999999", "U:41"), " Maintenance tonight "), "test");

        assertEquals(2, result.recipients());
        assertEquals(1, result.skippedNoPhone());
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(contains("INSERT INTO sms_messages"), args.capture());
        assertEquals("Maintenance tonight", args.getValue()[2]);
        assertEquals("notice:7:", args.getValue()[4]);
        assertEquals("{254711000001,254728085834}", args.getValue()[5], "the forged number and U:40 are not texted");
    }

    @Test
    void nobodyWithAPhoneIsRefused() {
        when(audience.people(eq(TENANT), any())).thenReturn(List.of(person("U:41", "ACCOUNT", null)));
        assertThrows(ApiException.class, () -> service.send(new SmsNoticeService.SendRequest(null, List.of("U:41"), "Hi"), "t"));
        verify(jdbc, never()).update(contains("INSERT INTO sms_messages"), any(Object[].class));
    }

    @Test
    void anEmptyOrLongMessageIsRefusedBeforeAnythingIsRead() {
        assertThrows(ApiException.class, () -> service.send(new SmsNoticeService.SendRequest(null, List.of("U:1"), " "), "t"));
        assertThrows(ApiException.class, () -> service.send(new SmsNoticeService.SendRequest(null, List.of("U:1"),
                "x".repeat(SmsNoticeService.MAX_CHARACTERS + 1)), "t"));
        assertThrows(ApiException.class, () -> service.send(new SmsNoticeService.SendRequest(null, List.of(), "Hi"), "t"));
        verify(audience, never()).people(any(), any());
    }

    @Test
    void aMessageNeedsACompany() {
        when(scope.resolveEffectiveCompanyScope(null)).thenReturn(null);
        assertThrows(ApiException.class, () -> service.send(new SmsNoticeService.SendRequest(null, List.of("U:1"), "Hi"), "t"));
    }

    @Test
    void theWholeCompanyIsStoredAsNoScopeAndAPartAsItsLists() throws Exception {
        assertNull(service.toJson(AudienceScope.everyone()));
        assertNull(service.toJson(new AudienceScope(null, null, null, null, Set.of("PPPOE", "HOTSPOT", "ACCOUNT"), 0)));
        String stored = service.toJson(new AudienceScope(List.of(2L), null, null, null, Set.of("pppoe", "bogus"), 30));
        AudienceScope back = new ObjectMapper().readValue(stored, AudienceScope.class);
        assertEquals(List.of(2L), back.regionIds());
        assertEquals(Set.of("PPPOE"), back.kinds());
        assertEquals(30, back.hotspotWithinDays());
        assertFalse(stored.contains("everyone"));
    }

    @Test
    void scopeIncludesEveryKindWhenNoneIsChosen() {
        assertTrue(AudienceScope.everyone().includes("HOTSPOT"));
        assertFalse(new AudienceScope(null, null, null, null, Set.of("PPPOE"), null).includes("HOTSPOT"));
        assertEquals("{1,5}", NetworkAudienceService.array(List.of(1L, 5L)));
        assertEquals("{}", NetworkAudienceService.array(List.of()));
        assertNull(NetworkAudienceService.usableEmail("no-at-sign"));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }
}
