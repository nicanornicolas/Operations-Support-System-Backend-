package com.ikonex.ibs_api.tickets.service;

import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.systemsetup.repository.SystemUserRepository;
import com.ikonex.ibs_api.tickets.entity.Ticket;
import com.ikonex.ibs_api.tickets.enums.TicketPriority;
import com.ikonex.ibs_api.tickets.enums.TicketStatus;
import com.ikonex.ibs_api.tickets.repository.TicketCommentRepository;
import com.ikonex.ibs_api.tickets.repository.TicketRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class TicketServiceEscalationTest {
    @Test
    void processEscalationBatchFlushesAfterSaveAll() {
        TicketRepository ticketRepository = mock(TicketRepository.class);
        TicketService ticketService = new TicketService(
                ticketRepository,
                mock(TicketCommentRepository.class),
                mock(SystemUserRepository.class),
                mock(CustomerRepository.class),
                mock(CustomerUserRepository.class),
                mock(PppoeAccountRepository.class),
                mock(NetworkRouterRepository.class),
                mock(EmailSenderService.class)
        );
        Ticket ticket = Ticket.builder()
                .ticketNumber("TKT-1")
                .title("Late")
                .description("Late")
                .status(TicketStatus.OPEN)
                .priority(TicketPriority.HIGH)
                .slaDeadline(LocalDateTime.now().minusHours(1))
                .isEscalated(false)
                .build();

        ticketService.processEscalationBatch(List.of(ticket));

        assertThat(ticket.getIsEscalated()).isTrue();
        verify(ticketRepository).saveAll(List.of(ticket));
        verify(ticketRepository).flush();
    }
}
