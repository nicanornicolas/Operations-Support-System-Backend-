package com.ikonex.ibs_api.tickets.scheduler;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.tickets.entity.Ticket;
import com.ikonex.ibs_api.tickets.repository.TicketRepository;
import com.ikonex.ibs_api.tickets.service.TicketService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;

@Slf4j
@Component
@RequiredArgsConstructor
public class SlaEscalationScheduler {

    private final TicketRepository ticketRepository;
    private final TicketService ticketService;
    private final TenantRunner tenantRunner;
    private static final int BATCH_SIZE = 100;
    private static final int MAX_BATCH_ITERATIONS = 20;

    /**
     * Runs every 10 minutes to check for overdue tickets and escalate them in batches.
     */
    @Scheduled(fixedRate = 600000)
    public void checkSlaBreaches() {
        LocalDateTime now = BusinessTime.nowEat();
        log.info("Checking for SLA breaches at {}", now);
        if (!ZoneId.systemDefault().equals(BusinessTime.EAT_ZONE)) {
            log.debug("SLA scheduler JVM timezone {} differs from business timezone {}; using EAT now {}",
                    ZoneId.systemDefault(), BusinessTime.EAT_ZONE, now);
        } else {
            log.debug("SLA scheduler using EAT now {} with matching JVM timezone {}", now, ZoneId.systemDefault());
        }

        Page<Ticket> overduePage;
        int iterations = 0;

        do {
            // Always fetch the first page because processed tickets will no longer match the criteria
            Pageable pageable = PageRequest.of(0, BATCH_SIZE);
            overduePage = ticketRepository.findOverdueTickets(now, pageable);
            
            if (overduePage.isEmpty()) {
                break;
            }

            // one escalation transaction per company
            tenantRunner.forEachCompanyBatch("job:sla-escalation", overduePage.getContent(),
                    ticket -> tenantRunner.tenantIdOf(ticket.getCompanyId()), ticketService::processEscalationBatch);
            iterations++;
            if (iterations >= MAX_BATCH_ITERATIONS) {
                log.error("SLA escalation scheduler exceeded {} batch iterations; remaining tickets will be picked up on the next tick", MAX_BATCH_ITERATIONS);
                break;
            }
        } while (overduePage.hasNext());

        log.info("SLA breach check completed.");
    }
}
