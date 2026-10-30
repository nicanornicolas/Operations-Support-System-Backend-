package com.ikonex.ibs_api.notification.staffalerts;

import com.ikonex.ibs_api.security.Roles;
import com.ikonex.ibs_api.tickets.entity.Ticket;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Ticket alerts: opened (admins and the station's support staff), assigned (the agent), overdue (agent and admins). */
public final class TicketStaffAlerts {

    static final Set<String> SUPPORT = Set.of(Roles.CUSTOMER_SERVICE, Roles.FINANCE_MANAGER);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);
    private static final String LINK = "/customers/tickets";

    private TicketStaffAlerts() {
    }

    public static StaffAlert created(Ticket ticket, UUID tenantId) {
        String body = "A new ticket was opened.\n\n" + details(ticket);
        return new StaffAlert(StaffAlertType.TICKET_CREATED, tenantId, "ticket-created:" + ticket.getIdxno(),
                "New ticket " + ticket.getTicketNumber() + ": " + ticket.getTitle(), body, LINK, null,
                StaffAlert.Audience.roles(Set.of(Roles.COMPANY_ADMIN)).withStation(SUPPORT, station(ticket)));
    }

    public static StaffAlert assigned(Ticket ticket, UUID tenantId) {
        Long agent = ticket.getAssignedAgent() == null ? null : ticket.getAssignedAgent().getIdxno();
        if (agent == null) {
            return null;
        }
        String body = "Ticket " + ticket.getTicketNumber() + " was assigned to you.\n\n" + details(ticket);
        String sms = "IBS: ticket " + ticket.getTicketNumber() + " assigned to you: " + ticket.getTitle();
        return new StaffAlert(StaffAlertType.TICKET_ASSIGNED, tenantId,
                "ticket-assigned:" + ticket.getIdxno() + ":" + agent,
                "Ticket assigned to you: " + ticket.getTicketNumber(), body, LINK,
                sms.length() > 160 ? sms.substring(0, 160) : sms,
                StaffAlert.Audience.roles(Set.of()).withUsers(List.of(agent)));
    }

    public static StaffAlert overdue(Ticket ticket, UUID tenantId) {
        Long agent = ticket.getAssignedAgent() == null ? null : ticket.getAssignedAgent().getIdxno();
        String body = "Ticket " + ticket.getTicketNumber() + " passed its response deadline and is now escalated.\n\n"
                + details(ticket)
                + (agent == null ? "\nNobody is assigned to it yet." : "");
        return new StaffAlert(StaffAlertType.TICKET_SLA_BREACHED, tenantId, "ticket-overdue:" + ticket.getIdxno(),
                "Ticket overdue: " + ticket.getTicketNumber(), body, LINK, null,
                StaffAlert.Audience.roles(Set.of(Roles.COMPANY_ADMIN)).withUsers(agent == null ? List.of() : List.of(agent)));
    }

    private static String details(Ticket ticket) {
        StringBuilder text = new StringBuilder()
                .append("Ticket: ").append(ticket.getTicketNumber()).append('\n')
                .append("Title: ").append(ticket.getTitle()).append('\n');
        if (ticket.getPriority() != null) {
            text.append("Priority: ").append(ticket.getPriority()).append('\n');
        }
        if (ticket.getCustomer() != null && ticket.getCustomer().getFullName() != null) {
            text.append("Customer: ").append(ticket.getCustomer().getFullName()).append('\n');
        }
        if (ticket.getAssignedAgent() != null && ticket.getAssignedAgent().getFullName() != null) {
            text.append("Assigned to: ").append(ticket.getAssignedAgent().getFullName()).append('\n');
        }
        if (ticket.getSlaDeadline() != null) {
            text.append("Deadline: ").append(ticket.getSlaDeadline().format(TIME)).append(" (Nairobi time)\n");
        }
        if (ticket.getDescription() != null && !ticket.getDescription().isBlank()) {
            String description = ticket.getDescription().strip();
            text.append('\n').append(description.length() > 500 ? description.substring(0, 500) + "..." : description)
                    .append('\n');
        }
        return text.toString();
    }

    private static Long station(Ticket ticket) {
        String station = ticket.getStationId();
        if (station == null || !station.trim().matches("\\d+")) {
            return null;
        }
        return Long.parseLong(station.trim());
    }
}
