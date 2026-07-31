package com.ikonex.ibs_api.tickets.scheduler;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.tickets.entity.Ticket;
import com.ikonex.ibs_api.tickets.repository.TicketRepository;
import com.ikonex.ibs_api.tickets.service.TicketService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SlaEscalationSchedulerTest {
    @Test
    void checkSlaBreachesUsesAfricaNairobiNowEvenWhenJvmDefaultIsUtc() {
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            TicketRepository ticketRepository = mock(TicketRepository.class);
            TicketService ticketService = mock(TicketService.class);
            SlaEscalationScheduler scheduler = new SlaEscalationScheduler(ticketRepository, ticketService);
            org.mockito.ArgumentCaptor<LocalDateTime> nowCaptor = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
            when(ticketRepository.findOverdueTickets(nowCaptor.capture(), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of()));

            scheduler.checkSlaBreaches();

            long driftSeconds = Duration.between(BusinessTime.nowEat(), nowCaptor.getValue()).abs().getSeconds();
            assertThat(driftSeconds).isLessThan(60);
        } finally {
            TimeZone.setDefault(original);
        }
    }
}
