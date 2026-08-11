package com.ikonex.ibs_api.tickets.entity;

import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.tickets.enums.TicketPriority;
import com.ikonex.ibs_api.tickets.enums.TicketStatus;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "tickets")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Ticket {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idxno")
    private Long idxno;

    @Column(name = "ticket_number", nullable = false, unique = true, length = 20)
    private String ticketNumber;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "description", columnDefinition = "TEXT", nullable = false)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private TicketStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 20)
    private TicketPriority priority;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "creator_user_id")
    private CustomerUser creatorUser;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "creator_customer_id")
    private Customer creatorCustomer;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assigned_agent_id")
    private CustomerUser assignedAgent;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "router_id")
    private NetworkRouter router;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pppoe_account_id")
    private PppoeAccount pppoeAccount;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @Column(name = "sla_deadline", nullable = false)
    private LocalDateTime slaDeadline;

    @Column(name = "is_escalated")
    @Builder.Default
    private Boolean isEscalated = false;

    @Column(name = "is_active")
    @Builder.Default
    private Boolean isActive = true;

    @Column(name = "pppoe_username", length = 100)
    private String pppoeUsername;

    @Column(name = "pppoe_router_ip", length = 100)
    private String pppoeRouterIp;

    @Column(name = "pppoe_account_status", length = 50)
    private String pppoeAccountStatus;

    @Version
    @Column(name = "version")
    private Long version;

    @PrePersist
    protected void onCreate() {
        createdAt = BusinessTime.nowEat();
        updatedAt = BusinessTime.nowEat();
        warnIfSlaDeadlineLooksTimezoneDrifted();
    }

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @PreUpdate
    protected void onUpdate() {
        updatedAt = BusinessTime.nowEat();
        warnIfSlaDeadlineLooksTimezoneDrifted();
    }

    private void warnIfSlaDeadlineLooksTimezoneDrifted() {
        if (slaDeadline == null) {
            return;
        }
        long hoursFromEatNow = java.time.Duration.between(BusinessTime.nowEat(), slaDeadline).abs().toHours();
        if (hoursFromEatNow > 24 * 366) {
            org.slf4j.LoggerFactory.getLogger(Ticket.class)
                    .warn("Ticket {} has SLA deadline {} far from Africa/Nairobi wall clock; verify writer used BusinessTime.nowEat()", ticketNumber, slaDeadline);
        }
    }
}
