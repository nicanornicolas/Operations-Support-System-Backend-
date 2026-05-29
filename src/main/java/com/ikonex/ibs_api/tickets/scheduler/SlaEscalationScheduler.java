package com.ikonex.ibs_api.tickets.scheduler;

import com.ikonex.ibs_api.tickets.entity.Ticket;
import com.ikonex.ibs_api.tickets.repository.TicketRepository;
import com.ikonex.ibs_api.tickets.service.TicketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class SlaEscalationScheduler {

    private final TicketRepository ticketRepository;
    private final TicketService ticketService;
    private static final int BATCH_SIZE = 100;

    /**
     * Runs every 10 minutes to check for overdue tickets and escalate them in batches.
     */
    @Scheduled(fixedRate = 600000)
    public void checkSlaBreaches() {
        log.info("Checking for SLA breaches at {}", LocalDateTime.now());
        
        LocalDateTime now = LocalDateTime.now();
        Page<Ticket> overduePage;

        do {
            // Always fetch the first page because processed tickets will no longer match the criteria
            Pageable pageable = PageRequest.of(0, BATCH_SIZE);
            overduePage = ticketRepository.findOverdueTickets(now, pageable);
            
            if (overduePage.isEmpty()) {
                break;
            }

            ticketService.processEscalationBatch(overduePage.getContent());
        } while (overduePage.hasNext());

        log.info("SLA breach check completed.");
    }
}
