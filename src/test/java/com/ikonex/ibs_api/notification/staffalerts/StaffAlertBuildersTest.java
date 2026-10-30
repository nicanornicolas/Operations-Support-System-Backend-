package com.ikonex.ibs_api.notification.staffalerts;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.Roles;
import com.ikonex.ibs_api.tickets.entity.Ticket;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StaffAlertBuildersTest {

    private static final UUID TENANT = UUID.randomUUID();

    private static Ticket ticket(CustomerUser agent, String station) {
        Ticket ticket = new Ticket();
        ticket.setIdxno(12L);
        ticket.setTicketNumber("TKT-20261030-0012");
        ticket.setTitle("No internet");
        ticket.setDescription("Customer at block B cannot connect");
        ticket.setAssignedAgent(agent);
        ticket.setStationId(station);
        ticket.setSlaDeadline(LocalDateTime.of(2026, 10, 30, 14, 0));
        return ticket;
    }

    private static CustomerUser agent() {
        CustomerUser agent = new CustomerUser();
        agent.setIdxno(33L);
        return agent;
    }

    @Test
    void aNewTicketGoesToAdminsAndTheStationsSupportStaff() {
        StaffAlert alert = TicketStaffAlerts.created(ticket(null, "4"), TENANT);
        assertEquals(Set.of(Roles.COMPANY_ADMIN), alert.audience().roles());
        assertEquals(TicketStaffAlerts.SUPPORT, alert.audience().stationRoles());
        assertEquals(4L, alert.audience().stationIdxno());
        assertEquals("ticket-created:12", alert.eventKey());
        assertTrue(alert.body().contains("Customer at block B"));
    }

    @Test
    void anAssignmentGoesToTheAgentOnlyAndAgainForANewAgent() {
        StaffAlert alert = TicketStaffAlerts.assigned(ticket(agent(), null), TENANT);
        assertEquals(List.of(33L), alert.audience().userIds());
        assertTrue(alert.audience().roles().isEmpty());
        assertEquals("ticket-assigned:12:33", alert.eventKey());
        assertTrue(alert.smsText().length() <= 160);
        assertNull(TicketStaffAlerts.assigned(ticket(null, null), TENANT));
    }

    @Test
    void anOverdueTicketGoesToTheAgentAndTheAdmins() {
        StaffAlert alert = TicketStaffAlerts.overdue(ticket(agent(), "STN-X"), TENANT);
        assertEquals(List.of(33L), alert.audience().userIds());
        assertEquals(Set.of(Roles.COMPANY_ADMIN), alert.audience().roles());
        StaffAlert unassigned = TicketStaffAlerts.overdue(ticket(null, null), TENANT);
        assertTrue(unassigned.body().contains("Nobody is assigned"));
    }

    @Test
    void aDiscoveredRouterGoesToTheCompanysAdminsOncePerMac() {
        StaffAlert alert = RouterStaffAlerts.discovered(TENANT, "10.0.0.9", "aa:bb:cc:dd:ee:ff", "ether2");
        assertEquals("router-discovered:AA:BB:CC:DD:EE:FF", alert.eventKey());
        assertEquals(Set.of(Roles.COMPANY_ADMIN), alert.audience().roles());
        assertNull(alert.smsText());
    }

    @Test
    void outageLengthsReadNaturally() {
        assertEquals("12 min", RouterStaffAlerts.human(Duration.ofMinutes(12)));
        assertEquals("3 h 5 min", RouterStaffAlerts.human(Duration.ofMinutes(185)));
        assertEquals("3 days 2 h", RouterStaffAlerts.human(Duration.ofHours(74)));
    }

    @Test
    void messagingFailuresBelowTheThresholdStayQuiet() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        StaffAlertWatch watch = new StaffAlertWatch(jdbc, mock(TenantRunner.class), mock(StaffAlertService.class),
                mock(RouterStaffAlerts.class), null, null, null, null, false, 10);
        when(jdbc.queryForMap(anyString())).thenReturn(Map.of("sms_failed", 2L, "sms_expired", 3L, "sms_waiting", 0L,
                "bulk_failed", 0L, "alerts_failed", 0L));
        assertNull(watch.messagingFailures(LocalDateTime.of(2026, 10, 30, 9, 15)));

        when(jdbc.queryForMap(anyString())).thenReturn(Map.of("sms_failed", 0L, "sms_expired", 40L, "sms_waiting", 70L,
                "bulk_failed", 0L, "alerts_failed", 0L));
        StaffAlert alert = watch.messagingFailures(LocalDateTime.of(2026, 10, 30, 9, 15));
        assertEquals("messaging:2026-10-30T6", alert.eventKey());
        assertNull(alert.tenantId());
        assertTrue(alert.audience().platformAdmins());
        assertTrue(alert.body().contains("SMS_ENABLED"), "says why every text expires");
    }

    @Test
    void paymentStatusesAreExplainedInPlainWords() {
        assertEquals("paid, internet not given", StaffAlertWatch.describe("PAID_PROVISIONING_FAILED"));
        assertEquals("paid, not posted to the ledger", StaffAlertWatch.describe("PAID_GL_PENDING"));
    }
}
