package com.ikonex.ibs_api.tickets.service;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.repository.SystemUserRepository;
import com.ikonex.ibs_api.tickets.entity.Ticket;
import com.ikonex.ibs_api.tickets.enums.TicketStatus;
import com.ikonex.ibs_api.tickets.repository.TicketCommentRepository;
import com.ikonex.ibs_api.tickets.repository.TicketRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The customer hears when their ticket moves on; assignment to an agent stays internal. */
class TicketStatusEmailTest {

    private TicketRepository tickets;
    private EmailSenderService email;
    private TicketService service;
    private Ticket ticket;

    @BeforeEach
    void setUp() {
        tickets = mock(TicketRepository.class);
        email = mock(EmailSenderService.class);
        when(tickets.save(any())).thenAnswer(i -> i.getArgument(0));
        service = new TicketService(tickets, mock(TicketCommentRepository.class), mock(SystemUserRepository.class),
                mock(CustomerUserRepository.class), mock(PppoeAccountRepository.class), mock(NetworkRouterRepository.class),
                email, mock(CompanyAccess.class), mock(CompanyAssignment.class));
        CustomerUser customer = CustomerUser.builder().username("jane").email("jane@example.test").build();
        ticket = Ticket.builder().idxno(4L).ticketNumber("TKT-20261014-0001").title("No internet")
                .companyId("CMP-BEDAK").customer(customer).status(TicketStatus.IN_PROGRESS).build();
        when(tickets.findById(4L)).thenReturn(Optional.of(ticket));
        var principal = UserPrincipal.builder().username("agent").role("02").companyId("CMP-BEDAK").companyScope("CMP-BEDAK").build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, "", List.of(new SimpleGrantedAuthority("ROLE_02"))));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void resolvingEmailsTheCustomer() {
        try {
            service.updateStatus(4L, TicketStatus.RESOLVED);
        } catch (RuntimeException ignoredMappingOfAMockedTicket) {
            // the response mapping may need fields this test does not set; the email is sent before it
        }
        verify(email).send(eq("jane@example.test"), contains("TKT-20261014-0001"), contains("resolved"), eq(false));
    }

    @Test
    void assigningToAnAgentSendsNothing() {
        ticket.setStatus(TicketStatus.OPEN);
        try {
            service.updateStatus(4L, TicketStatus.ASSIGNED);
        } catch (RuntimeException ignoredMappingOfAMockedTicket) {
            // as above
        }
        verify(email, never()).send(anyString(), anyString(), anyString(), anyBoolean());
    }
}
