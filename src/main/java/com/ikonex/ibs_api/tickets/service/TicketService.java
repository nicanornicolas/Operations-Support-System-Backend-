package com.ikonex.ibs_api.tickets.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.systemsetup.repository.SystemUserRepository;
import com.ikonex.ibs_api.tickets.dto.*;
import com.ikonex.ibs_api.tickets.entity.Ticket;
import com.ikonex.ibs_api.tickets.entity.TicketComment;
import com.ikonex.ibs_api.tickets.enums.TicketStatus;
import com.ikonex.ibs_api.tickets.repository.TicketCommentRepository;
import com.ikonex.ibs_api.tickets.repository.TicketRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class TicketService {

    private final TicketRepository ticketRepository;
    private final TicketCommentRepository commentRepository;
    private final SystemUserRepository userRepository;
    private final CustomerRepository customerRepository;
    private final CustomerUserRepository customerUserRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final NetworkRouterRepository routerRepository;
    private final EmailSenderService emailService;

    @Transactional
    public TicketResponse createTicket(TicketRequest request) {
        Ticket ticket = Ticket.builder()
                .ticketNumber(generateTicketNumber())
                .title(request.getTitle())
                .description(request.getDescription())
                .status(TicketStatus.OPEN)
                .priority(request.getPriority())
                .slaDeadline(BusinessTime.nowEat().plusHours(request.getPriority().getSlaHours()))
                .isEscalated(false)
                .build();

        String stationId = request.getStationId() != null ? request.getStationId() : (com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser() != null ? com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser().getStationId() : null);
        String companyId = request.getCompanyId() != null ? request.getCompanyId() : (com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser() != null ? com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser().getCompanyId() : null);
        ticket.setStationId(stationId);
        ticket.setCompanyId(companyId);

        if (request.getCreatorUserId() != null) {
            CustomerUser creator = userRepository.findById(request.getCreatorUserId())
                    .orElseThrow(() -> new ApiException("Creator user not found", HttpStatus.NOT_FOUND));
            ticket.setCreatorUser(creator);
        }

        if (request.getCreatorCustomerId() != null) {
            Customer creator = customerRepository.findById(request.getCreatorCustomerId())
                    .orElseThrow(() -> new ApiException("Creator customer not found", HttpStatus.NOT_FOUND));
            ticket.setCreatorCustomer(creator);
        }

        if (request.getCustomerId() != null) {
            Customer customer = customerRepository.findById(request.getCustomerId())
                    .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
            ticket.setCustomer(customer);
        }

        if (request.getRouterId() != null) {
            routerRepository.findById(request.getRouterId()).ifPresent(ticket::setRouter);
        }

        resolvePppoeAccount(request, ticket).ifPresent(account -> attachPppoeContext(ticket, account));

        Ticket savedTicket = ticketRepository.save(ticket);
        
        // Notify customer or agent if applicable
        notifyTicketCreation(savedTicket);

        return mapToResponse(savedTicket);
    }

    @Transactional
    public TicketResponse assignTicket(Long ticketId, Long agentId) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new ApiException("Ticket not found", HttpStatus.NOT_FOUND));

        if (ticket.getStatus() != TicketStatus.OPEN) {
            throw new ApiException("Only OPEN tickets can be assigned", HttpStatus.BAD_REQUEST);
        }

        CustomerUser agent = userRepository.findById(agentId)
                .orElseThrow(() -> new ApiException("Agent not found", HttpStatus.NOT_FOUND));

        ticket.setAssignedAgent(agent);
        ticket.setStatus(TicketStatus.ASSIGNED);
        ticket.setUpdatedAt(LocalDateTime.now());

        return mapToResponse(ticketRepository.save(ticket));
    }

    @Transactional
    public TicketResponse updateStatus(Long ticketId, TicketStatus newStatus) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new ApiException("Ticket not found", HttpStatus.NOT_FOUND));

        validateStatusTransition(ticket.getStatus(), newStatus);

        ticket.setStatus(newStatus);
        ticket.setUpdatedAt(LocalDateTime.now());

        if (newStatus == TicketStatus.RESOLVED) {
            ticket.setResolvedAt(LocalDateTime.now());
        } else if (newStatus == TicketStatus.CLOSED) {
            ticket.setClosedAt(LocalDateTime.now());
        }

        return mapToResponse(ticketRepository.save(ticket));
    }

    private void validateStatusTransition(TicketStatus currentStatus, TicketStatus newStatus) {
        if (currentStatus == TicketStatus.CLOSED) {
            throw new ApiException("Closed tickets cannot be modified", HttpStatus.BAD_REQUEST);
        }

        if (currentStatus == newStatus) {
            return; // No change
        }

        boolean isValid = switch (currentStatus) {
            case OPEN -> newStatus == TicketStatus.ASSIGNED || newStatus == TicketStatus.CLOSED;
            case ASSIGNED -> newStatus == TicketStatus.IN_PROGRESS || newStatus == TicketStatus.OPEN || newStatus == TicketStatus.CLOSED;
            case IN_PROGRESS -> newStatus == TicketStatus.RESOLVED || newStatus == TicketStatus.ASSIGNED || newStatus == TicketStatus.CLOSED;
            case RESOLVED -> newStatus == TicketStatus.CLOSED || newStatus == TicketStatus.IN_PROGRESS;
            default -> false;
        };

        if (!isValid) {
            throw new ApiException("Invalid status transition from " + currentStatus + " to " + newStatus, HttpStatus.BAD_REQUEST);
        }
    }

    @Transactional
    public TicketCommentResponse addComment(Long ticketId, TicketCommentRequest request) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new ApiException("Ticket not found", HttpStatus.NOT_FOUND));

        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw new ApiException("Cannot add comments to a closed ticket", HttpStatus.BAD_REQUEST);
        }

        TicketComment comment = TicketComment.builder()
                .ticket(ticket)
                .comment(request.getComment())
                .build();

        if (request.getAuthorUserId() != null) {
            CustomerUser author = userRepository.findById(request.getAuthorUserId())
                    .orElseThrow(() -> new ApiException("Author user not found", HttpStatus.NOT_FOUND));
            comment.setAuthorUser(author);
        }

        if (request.getAuthorCustomerId() != null) {
            Customer author = customerRepository.findById(request.getAuthorCustomerId())
                    .orElseThrow(() -> new ApiException("Author customer not found", HttpStatus.NOT_FOUND));
            comment.setAuthorCustomer(author);
        }

        ticket.setUpdatedAt(LocalDateTime.now());
        ticketRepository.save(ticket);

        return mapCommentToResponse(commentRepository.save(comment));
    }

    public List<TicketResponse> getAllTickets() {
        List<Ticket> tickets;
        if (!com.ikonex.ibs_api.security.SecurityUtils.isSystemOrAdmin()) {
            com.ikonex.ibs_api.security.jwt.UserPrincipal user = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
            if (user != null && user.getStationId() != null && user.getCompanyId() != null) {
                tickets = ticketRepository.findByStationIdAndCompanyId(user.getStationId(), user.getCompanyId());
            } else {
                tickets = ticketRepository.findAll();
            }
        } else {
            tickets = ticketRepository.findAll();
        }
        return tickets.stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    public Page<TicketResponse> searchTickets(TicketStatus status,
                                              com.ikonex.ibs_api.tickets.enums.TicketPriority priority,
                                              Long assignedAgentId,
                                              Long customerId,
                                              Long routerId,
                                              LocalDateTime startDate,
                                              LocalDateTime endDate,
                                              Pageable pageable) {
        if (startDate != null && endDate != null && endDate.isBefore(startDate)) {
            throw new ApiException("endDate cannot be before startDate", HttpStatus.BAD_REQUEST);
        }
        String stationId = null;
        String companyId = null;
        if (!com.ikonex.ibs_api.security.SecurityUtils.isSystemOrAdmin()) {
            com.ikonex.ibs_api.security.jwt.UserPrincipal user = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
            if (user != null) {
                stationId = user.getStationId();
                companyId = user.getCompanyId();
            }
        }
        return ticketRepository.findAll(ticketSearchSpec(status, priority, assignedAgentId, customerId, routerId,
                        startDate, endDate, stationId, companyId), pageable)
                .map(this::mapToResponse);
    }

    private Specification<Ticket> ticketSearchSpec(TicketStatus status,
                                                   com.ikonex.ibs_api.tickets.enums.TicketPriority priority,
                                                   Long assignedAgentId,
                                                   Long customerId,
                                                   Long routerId,
                                                   LocalDateTime startDate,
                                                   LocalDateTime endDate,
                                                   String stationId,
                                                   String companyId) {
        return (root, query, cb) -> {
            java.util.List<jakarta.persistence.criteria.Predicate> predicates = new java.util.ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (priority != null) {
                predicates.add(cb.equal(root.get("priority"), priority));
            }
            if (assignedAgentId != null) {
                predicates.add(cb.equal(root.get("assignedAgent").get("idxno"), assignedAgentId));
            }
            if (customerId != null) {
                predicates.add(cb.equal(root.get("customer").get("idxno"), customerId));
            }
            if (routerId != null) {
                predicates.add(cb.equal(root.get("router").get("idxno"), routerId));
            }
            if (startDate != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), startDate));
            }
            if (endDate != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), endDate));
            }
            if (stationId != null && !stationId.isBlank()) {
                predicates.add(cb.equal(root.get("stationId"), stationId));
            }
            if (companyId != null && !companyId.isBlank()) {
                predicates.add(cb.equal(root.get("companyId"), companyId));
            }
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
    }

    public TicketMetricsResponse getTicketMetrics() {
        return TicketMetricsResponse.builder()
                .totalOpen(ticketRepository.countByStatus(TicketStatus.OPEN))
                .inProgress(ticketRepository.countByStatus(TicketStatus.IN_PROGRESS))
                .resolved(ticketRepository.countByStatus(TicketStatus.RESOLVED))
                .escalated(ticketRepository.countByIsEscalatedTrue())
                .breachedSla(ticketRepository.countBreachedSla(BusinessTime.nowEat()))
                .build();
    }

    public TicketResponse getTicket(Long id) {
        return ticketRepository.findById(id)
                .map(this::mapToResponse)
                .orElseThrow(() -> new ApiException("Ticket not found", HttpStatus.NOT_FOUND));
    }

    public List<TicketCommentResponse> getComments(Long ticketId) {
        return commentRepository.findByTicketIdxnoOrderByCreatedAtAsc(ticketId).stream()
                .map(this::mapCommentToResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public void processEscalationBatch(Iterable<Ticket> tickets) {
        log.info("Processing batch of tickets for escalation...");
        for (Ticket ticket : tickets) {
            ticket.setIsEscalated(true);
            ticket.setUpdatedAt(BusinessTime.nowEat());
            log.warn("Ticket {} has breached SLA and is now escalated.", ticket.getTicketNumber());
        }
        ticketRepository.saveAll(tickets);
        // Required so the scheduler's next page-0 query sees isEscalated=true and cannot reread the same batch.
        ticketRepository.flush();
    }

    private String generateTicketNumber() {
        String datePart = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        Long sequence = ticketRepository.getNextTicketNumberSequence();
        return String.format("TKT-%s-%04d", datePart, sequence);
    }

    private TicketResponse mapToResponse(Ticket ticket) {
        String customerName = ticket.getCustomer() != null ? ticket.getCustomer().getFullName() : "N/A";
        String agentName = ticket.getAssignedAgent() != null ? ticket.getAssignedAgent().getFullName() : "Unassigned";
        
        String creatorName = "System";
        if (ticket.getCreatorUser() != null) {
            creatorName = ticket.getCreatorUser().getFullName();
        } else if (ticket.getCreatorCustomer() != null) {
            creatorName = ticket.getCreatorCustomer().getFullName();
        }

        return TicketResponse.builder()
                .idxno(ticket.getIdxno())
                .ticketNumber(ticket.getTicketNumber())
                .title(ticket.getTitle())
                .description(ticket.getDescription())
                .status(ticket.getStatus())
                .priority(ticket.getPriority())
                .customerName(customerName)
                .assignedAgentName(agentName)
                .creatorName(creatorName)
                .pppoeAccountId(ticket.getPppoeAccount() != null ? ticket.getPppoeAccount().getId() : null)
                .pppoeUsername(ticket.getPppoeUsername())
                .pppoeRouterIp(ticket.getPppoeRouterIp())
                .pppoeNetworkDeviceId(ticket.getPppoeAccount() != null ? ticket.getPppoeAccount().getNetworkDeviceId() : null)
                .pppoeAccountStatus(ticket.getPppoeAccountStatus())
                .createdAt(ticket.getCreatedAt())
                .updatedAt(ticket.getUpdatedAt())
                .slaDeadline(ticket.getSlaDeadline())
                .isEscalated(ticket.getIsEscalated())
                .stationId(ticket.getStationId())
                .companyId(ticket.getCompanyId())
                .build();
    }

    private TicketCommentResponse mapCommentToResponse(TicketComment comment) {
        String authorName = "System";
        if (comment.getAuthorUser() != null) {
            authorName = comment.getAuthorUser().getFullName();
        } else if (comment.getAuthorCustomer() != null) {
            authorName = comment.getAuthorCustomer().getFullName();
        }

        return TicketCommentResponse.builder()
                .idxno(comment.getIdxno())
                .authorName(authorName)
                .comment(comment.getComment())
                .createdAt(comment.getCreatedAt())
                .build();
    }

    private java.util.Optional<PppoeAccount> resolvePppoeAccount(TicketRequest request, Ticket ticket) {
        if (request.getPppoeAccountId() != null) {
            return java.util.Optional.of(pppoeAccountRepository.findById(request.getPppoeAccountId())
                    .orElseThrow(() -> new ApiException("PPPoE account not found", HttpStatus.NOT_FOUND)));
        }

        if (request.getPppoeUsername() != null && !request.getPppoeUsername().isBlank()) {
            return java.util.Optional.of(pppoeAccountRepository.findByUsername(request.getPppoeUsername().trim())
                    .orElseThrow(() -> new ApiException("PPPoE account not found", HttpStatus.NOT_FOUND)));
        }

        if (ticket.getCustomer() == null || ticket.getCustomer().getUsername() == null) {
            return java.util.Optional.empty();
        }

        return customerUserRepository.findByUsername(ticket.getCustomer().getUsername())
                .flatMap(customerUser -> {
                    try {
                        java.util.UUID customerUuid = java.util.UUID.fromString(customerUser.getUserid());
                        return pppoeAccountRepository.findByCustomerId(customerUuid).stream().findFirst();
                    } catch (IllegalArgumentException ignored) {
                        return java.util.Optional.empty();
                    }
                });
    }

    private void attachPppoeContext(Ticket ticket, PppoeAccount account) {
        ticket.setPppoeAccount(account);
        ticket.setPppoeUsername(account.getUsername());
        ticket.setPppoeRouterIp(account.getRouterIp());
        ticket.setPppoeAccountStatus(account.getStatus() != null ? account.getStatus().name() : null);
    }

    private void notifyTicketCreation(Ticket ticket) {
        if (ticket.getCustomer() != null && ticket.getCustomer().getEmail() != null) {
            String subject = "New Ticket Created: " + ticket.getTicketNumber();
            String body = String.format("Dear %s,\n\nYour ticket %s has been created successfully.\n\nTitle: %s\nPriority: %s\n\nWe will get back to you soon.",
                    ticket.getCustomer().getFullName(), ticket.getTicketNumber(), ticket.getTitle(), ticket.getPriority());
            emailService.send(ticket.getCustomer().getEmail(), subject, body, false);
        }
    }
}
