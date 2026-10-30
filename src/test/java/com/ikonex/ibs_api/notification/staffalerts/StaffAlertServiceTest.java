package com.ikonex.ibs_api.notification.staffalerts;

import com.ikonex.ibs_api.customer.entity.SmsMessage;
import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.domain.platformfee.PlatformEntity;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.Roles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaffAlertServiceTest {

    private static final UUID TENANT = UUID.randomUUID();

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final TenantRunner tenantRunner = mock(TenantRunner.class);
    private final TenantRegistry registry = mock(TenantRegistry.class);
    private final PlatformEntity platform = mock(PlatformEntity.class);
    private final StaffAlertRecipients recipients = mock(StaffAlertRecipients.class);
    private final StaffAlertPreferences preferences = mock(StaffAlertPreferences.class);
    private final SmsService sms = mock(SmsService.class);
    private final EmailSenderService email = mock(EmailSenderService.class);
    private StaffAlertService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(tenantRunner.callAsPlatform(anyString(), any())).thenAnswer(inv -> ((Supplier<Object>) inv.getArgument(1)).get());
        when(tenantRunner.callForTenant(any(), anyString(), any())).thenAnswer(inv -> ((Supplier<Object>) inv.getArgument(2)).get());
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<Object>) inv.getArgument(0)).doInTransaction(null));
        when(registry.getCode(TENANT)).thenReturn("CMP-ADR-001");
        when(jdbc.queryForObject(contains("EXISTS"), eq(Boolean.class), any(), any())).thenReturn(false);
        when(jdbc.query(contains("INSERT INTO staff_alerts"), any(ResultSetExtractor.class), any(), any(), any(), any(), any()))
                .thenReturn(41L);
        when(jdbc.update(contains("INSERT INTO staff_alert_emails"), any(Object[].class))).thenReturn(1);
        when(sms.enqueue(any())).thenReturn(Optional.of(new SmsMessage()));
        service = new StaffAlertService(jdbc, tx, tenantRunner, registry, platform, recipients, preferences, sms, email,
                true, "https://beesmartbedak.com/");
    }

    private static StaffAlert routerDown() {
        return new StaffAlert(StaffAlertType.ROUTER_DOWN, TENANT, "router-down:1", "Router down: R1", "R1 is down.",
                "/network/routers/7/monitoring", "IBS alert: router R1 down",
                StaffAlert.Audience.roles(Set.of(Roles.COMPANY_ADMIN)));
    }

    private static StaffAlertRecipients.Recipient person(String id, String role, String mail, String phone) {
        return new StaffAlertRecipients.Recipient("USER", id, role, "P" + id, mail, phone);
    }

    @Test
    void emailsEveryoneWhoKeptItOnAndTextsOnlyThoseWhoGetTexts() {
        var admin = person("1", Roles.COMPANY_ADMIN, "admin@isp.co.ke", "0712345678");
        var support = person("2", Roles.CUSTOMER_SERVICE, "care@isp.co.ke", "0722000000");
        var quiet = person("3", Roles.COMPANY_ADMIN, "quiet@isp.co.ke", "0733000000");
        when(recipients.resolve(any(), eq("CMP-ADR-001"))).thenReturn(List.of(admin, support, quiet));
        when(preferences.choices(eq(StaffAlertType.ROUTER_DOWN), any())).thenReturn(Map.of(
                "USER:1", new StaffAlertPreferences.Choice(true, true),
                "USER:2", new StaffAlertPreferences.Choice(true, false),
                "USER:3", new StaffAlertPreferences.Choice(false, false)));

        StaffAlertService.Outcome outcome = service.deliver(routerDown());

        assertEquals(new StaffAlertService.Outcome(true, 2, 1), outcome);
        ArgumentCaptor<Object[]> rows = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, times(2)).update(contains("INSERT INTO staff_alert_emails"), rows.capture());
        assertEquals("admin@isp.co.ke", rows.getAllValues().get(0)[4]);
        assertEquals("care@isp.co.ke", rows.getAllValues().get(1)[4]);
        ArgumentCaptor<SmsService.SmsRequest> text = ArgumentCaptor.forClass(SmsService.SmsRequest.class);
        verify(sms).enqueue(text.capture());
        assertEquals("254712345678", text.getValue().phone());
        assertEquals("STAFF_ROUTER_DOWN", text.getValue().templateCode());
        assertEquals("staff:41:254712345678", text.getValue().dedupeKey());
    }

    @Test
    void theSameAddressIsEmailedOnceAndBadAddressesAreSkipped() {
        when(recipients.resolve(any(), any())).thenReturn(List.of(
                person("1", Roles.COMPANY_ADMIN, "Admin@ISP.co.ke", null),
                person("2", Roles.COMPANY_ADMIN, "admin@isp.co.ke ", null),
                person("3", Roles.COMPANY_ADMIN, "not-an-email", null)));
        when(preferences.choices(any(), any())).thenReturn(Map.of(
                "USER:1", new StaffAlertPreferences.Choice(true, false),
                "USER:2", new StaffAlertPreferences.Choice(true, false),
                "USER:3", new StaffAlertPreferences.Choice(true, false)));

        assertEquals(1, service.deliver(routerDown()).emails());
    }

    @Test
    void anAlertAlreadyRaisedSendsNothing() {
        when(jdbc.queryForObject(contains("EXISTS"), eq(Boolean.class), any(), any())).thenReturn(true);

        assertFalse(service.deliver(routerDown()).recorded());
        verify(recipients, never()).resolve(any(), any());
    }

    @Test
    void platformAlertsAreFiledUnderThePlatformRow() {
        UUID platformId = UUID.randomUUID();
        when(platform.find()).thenReturn(Optional.of(new PlatformEntity.Ref(platformId, "CMP-PLT-001", "Platform")));
        when(registry.getCode(platformId)).thenReturn("CMP-PLT-001");
        when(recipients.resolve(any(), eq("CMP-PLT-001"))).thenReturn(List.of(
                new StaffAlertRecipients.Recipient("PLATFORM_ADMIN", "9", Roles.SYSADMIN, "root", "ops@ikonex.co.ke", null)));
        when(preferences.choices(any(), any())).thenReturn(Map.of("PLATFORM_ADMIN:9", new StaffAlertPreferences.Choice(true, false)));

        StaffAlert alert = new StaffAlert(StaffAlertType.NIGHTLY_BATCH_FAILED, null, "eod-failed:x", "EOD failed", "body",
                null, null, StaffAlert.Audience.platform());
        assertEquals(1, service.deliver(alert).emails());
        verify(tenantRunner).callForTenant(eq(platformId), anyString(), any());
    }

    @Test
    void withoutAPlatformRowPlatformAdminsAreStillEmailed() {
        when(platform.find()).thenReturn(Optional.empty());
        when(recipients.resolve(any(), any())).thenReturn(List.of(
                new StaffAlertRecipients.Recipient("PLATFORM_ADMIN", "9", Roles.SYSADMIN, "root", "ops@ikonex.co.ke", null)));
        when(preferences.choices(any(), any())).thenReturn(Map.of("PLATFORM_ADMIN:9", new StaffAlertPreferences.Choice(true, false)));

        service.deliver(new StaffAlert(StaffAlertType.SMS_CREDIT_LOW, null, "sms-credit:x", "Low", "body", null, null,
                StaffAlert.Audience.platform()));

        verify(email).send(eq("ops@ikonex.co.ke"), eq("Low"), anyString(), eq(false));
    }

    @Test
    void theBodyLinksToTheScreenAndToTheAlertSettings() {
        String body = service.fullBody(routerDown(), "CMP-ADR-001");
        assertTrue(body.contains("Open: https://beesmartbedak.com/network/routers/7/monitoring"));
        assertTrue(body.contains("https://beesmartbedak.com/account/alerts"));
        assertTrue(body.contains("at CMP-ADR-001"));
    }

    @Test
    void textsAreOnlyOfferedWhereTheAlertSaysSo() {
        assertTrue(StaffAlertType.ROUTER_DOWN.smsByDefault(Roles.COMPANY_ADMIN));
        assertFalse(StaffAlertType.ROUTER_DOWN.smsByDefault(Roles.CUSTOMER_SERVICE));
        assertFalse(StaffAlertType.PAYMENT_EXCEPTIONS.offersSms());
        assertFalse(StaffAlertType.ACCOUNT_CREATED.switchableFor(Roles.COMPANY_ADMIN));
        assertTrue(StaffAlertType.SMS_CREDIT_LOW.switchableFor(Roles.SYSADMIN));
        assertFalse(StaffAlertType.SMS_CREDIT_LOW.switchableFor(Roles.COMPANY_ADMIN));
    }

    @Test
    void aWelcomeIsOnlyRaisedForAUsableAddress() {
        StaffAlertService spy = org.mockito.Mockito.spy(service);
        org.mockito.Mockito.doNothing().when(spy).raise(any());
        spy.welcome(5L, "jane", "Jane", "no-address", "CMP-ADR-001", "ADMIN");
        verify(spy, never()).raise(any());
        spy.welcome(5L, "jane", "Jane", "jane@isp.co.ke", "CMP-ADR-001", "ADMIN");
        ArgumentCaptor<StaffAlert> raised = ArgumentCaptor.forClass(StaffAlert.class);
        verify(spy).raise(raised.capture());
        assertEquals("welcome:5", raised.getValue().eventKey());
        assertEquals(List.of(5L), raised.getValue().audience().userIds());
        assertTrue(raised.getValue().body().contains("/forgot-password?email=jane%40isp.co.ke"));
        assertFalse(raised.getValue().body().contains("password:"), "never a password in the email");
    }
}
