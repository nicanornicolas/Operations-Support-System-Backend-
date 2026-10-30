package com.ikonex.ibs_api.tickets.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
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
    private final CustomerUserRepository customerUserRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final NetworkRouterRepository routerRepository;
    private final EmailSenderService emailService;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAccess companyAccess;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;

    /** Staff alerts (new, assigned, overdue); absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.notification.staffalerts.StaffAlertService staffAlerts;

    private void alertStaff(java.util.function.BiFunction<Ticket, java.util.UUID,
            com.ikonex.ibs_api.notification.staffalerts.StaffAlert> build, Ticket ticket) {
        if (staffAlerts == null) {
            return;
        }
        try {
            java.util.UUID tenantId = staffAlerts.tenantOf(ticket.getCompanyId());
            if (tenantId != null) {
                staffAlerts.raise(build.apply(ticket, tenantId));
            }
        } catch (RuntimeException ex) {
            log.warn("Ticket {}: staff alert not raised: {}", ticket.getTicketNumber(), ex.getMessage());
        }
    }

    /** A ticket of another company is "not found", the same answer as one that does not exist (D-11). */
    private Ticket findTicket(Long ticketId) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new ApiException("Ticket not found", HttpStatus.NOT_FOUND));
        companyAccess.requireOrNotFound(ticket.getCompanyId(), "Ticket not found");
        // a customer reaches only their own tickets; another customer's is "not found"
        if (callerIsCustomer() && !ownedBy(ticket, callerCustomer().orElse(null))) {
            throw new ApiException("Ticket not found", HttpStatus.NOT_FOUND);
        }
        return ticket;
    }

    /**
     * Customers (role 05) use the same endpoints as staff. Until 2026-10-13 nothing told
     * them apart: a signed-in customer could list, open and comment on every ticket of
     * their company, and assign or close them. A customer now sees and writes only tickets
     * raised by or for their own account, and staff actions are refused.
     */
    private boolean callerIsCustomer() {
        var user = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        return user != null && com.ikonex.ibs_api.security.Roles.CUSTOMER.equals(
                com.ikonex.ibs_api.systemsetup.RoleKeys.resolve(user.getRole()).orElse(""));
    }

    /** The signed-in customer's own account; empty when it cannot be found (then nothing is theirs). */
    private java.util.Optional<CustomerUser> callerCustomer() {
        var user = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        return user == null || user.getUsername() == null
                ? java.util.Optional.empty()
                : customerUserRepository.findByUsername(user.getUsername());
    }

    private static boolean ownedBy(Ticket ticket, CustomerUser customer) {
        if (customer == null || customer.getIdxno() == null) {
            return false;
        }
        return (ticket.getCustomer() != null && customer.getIdxno().equals(ticket.getCustomer().getIdxno()))
                || (ticket.getCreatorCustomer() != null
                        && customer.getIdxno().equals(ticket.getCreatorCustomer().getIdxno()));
    }

    private void refuseCustomers() {
        if (callerIsCustomer()) {
            throw new ApiException("This action is for staff", HttpStatus.FORBIDDEN);
        }
    }

    /** People and routers attached to a ticket must belong to the ticket's own company. */
    private void requireSameCompany(String ticketCompany, String otherCompany, String notFoundMessage) {
        if (otherCompany == null || !otherCompany.trim().equalsIgnoreCase(ticketCompany)) {
            throw new ApiException(notFoundMessage, HttpStatus.NOT_FOUND);
        }
    }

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
        // The caller's own company; only a SYSADMIN may name one (or have one selected). A company
        // sent by anyone else is refused, never trusted.
        String companyId = companyAssignment.resolveForNewRecord(request.getCompanyId());
        ticket.setStationId(stationId);
        ticket.setCompanyId(companyId);

        // A customer raises a ticket for themself only: whoever the request names is ignored.
        boolean byCustomer = callerIsCustomer();
        if (byCustomer) {
            CustomerUser self = callerCustomer()
                    .orElseThrow(() -> new ApiException("Customer account not found", HttpStatus.NOT_FOUND));
            requireSameCompany(companyId, self.getCompanyId(), "Customer account not found");
            ticket.setCreatorCustomer(self);
            ticket.setCustomer(self);
        }

        if (!byCustomer && request.getCreatorUserId() != null) {
            CustomerUser creator = userRepository.findById(request.getCreatorUserId())
                    .orElseThrow(() -> new ApiException("Creator user not found", HttpStatus.NOT_FOUND));
            requireSameCompany(companyId, creator.getCompanyId(), "Creator user not found");
            ticket.setCreatorUser(creator);
        }

        if (!byCustomer && request.getCreatorCustomerId() != null) {
            CustomerUser creator = customerUserRepository.findById(request.getCreatorCustomerId())
                    .orElseThrow(() -> new ApiException("Creator customer not found", HttpStatus.NOT_FOUND));
            requireSameCompany(companyId, creator.getCompanyId(), "Creator customer not found");
            ticket.setCreatorCustomer(creator);
        }

        if (!byCustomer && request.getCustomerId() != null) {
            CustomerUser customer = customerUserRepository.findById(request.getCustomerId())
                    .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
            requireSameCompany(companyId, customer.getCompanyId(), "Customer not found");
            ticket.setCustomer(customer);
        }

        if (request.getRouterId() != null) {
            routerRepository.findById(request.getRouterId())
                    .filter(router -> router.getCompanyId() != null && router.getCompanyId().trim().equalsIgnoreCase(companyId))
                    .ifPresent(ticket::setRouter);
        }

        resolvePppoeAccount(request, ticket).ifPresent(account -> {
            requireSameCompany(companyId, account.getCompanyId(), "PPPoE account not found");
            attachPppoeContext(ticket, account);
        });

        Ticket savedTicket = ticketRepository.save(ticket);
        
        // Notify customer or agent if applicable
        notifyTicketCreation(savedTicket);
        alertStaff(com.ikonex.ibs_api.notification.staffalerts.TicketStaffAlerts::created, savedTicket);

        return mapToResponse(savedTicket);
    }

    @Transactional
    public TicketResponse assignTicket(Long ticketId, Long agentId) {
        refuseCustomers();
        Ticket ticket = findTicket(ticketId);

        if (ticket.getStatus() != TicketStatus.OPEN) {
            throw new ApiException("Only OPEN tickets can be assigned", HttpStatus.BAD_REQUEST);
        }

        CustomerUser agent = userRepository.findById(agentId)
                .orElseThrow(() -> new ApiException("Agent not found", HttpStatus.NOT_FOUND));
        requireSameCompany(ticket.getCompanyId(), agent.getCompanyId(), "Agent not found");

        ticket.setAssignedAgent(agent);
        ticket.setStatus(TicketStatus.ASSIGNED);
        ticket.setUpdatedAt(LocalDateTime.now());

        Ticket saved = ticketRepository.save(ticket);
        alertStaff(com.ikonex.ibs_api.notification.staffalerts.TicketStaffAlerts::assigned, saved);
        return mapToResponse(saved);
    }

    @Transactional
    public TicketResponse updateStatus(Long ticketId, TicketStatus newStatus) {
        refuseCustomers();
        Ticket ticket = findTicket(ticketId);

        validateStatusTransition(ticket.getStatus(), newStatus);
        boolean changed = ticket.getStatus() != newStatus;

        ticket.setStatus(newStatus);
        ticket.setUpdatedAt(LocalDateTime.now());

        if (newStatus == TicketStatus.RESOLVED) {
            ticket.setResolvedAt(LocalDateTime.now());
        } else if (newStatus == TicketStatus.CLOSED) {
            ticket.setClosedAt(LocalDateTime.now());
        }

        Ticket saved = ticketRepository.save(ticket);
        if (changed) {
            notifyStatusChange(saved);
        }
        return mapToResponse(saved);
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
        Ticket ticket = findTicket(ticketId);

        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw new ApiException("Cannot add comments to a closed ticket", HttpStatus.BAD_REQUEST);
        }

        TicketComment comment = TicketComment.builder()
                .ticket(ticket)
                .comment(request.getComment())
                .build();

        // a customer's comment is always signed with their own account
        boolean byCustomer = callerIsCustomer();
        if (byCustomer) {
            callerCustomer().ifPresent(comment::setAuthorCustomer);
        }

        if (!byCustomer && request.getAuthorUserId() != null) {
            CustomerUser author = userRepository.findById(request.getAuthorUserId())
                    .orElseThrow(() -> new ApiException("Author user not found", HttpStatus.NOT_FOUND));
            comment.setAuthorUser(author);
        }

        if (!byCustomer && request.getAuthorCustomerId() != null) {
            CustomerUser author = customerUserRepository.findById(request.getAuthorCustomerId())
                    .orElseThrow(() -> new ApiException("Author customer not found", HttpStatus.NOT_FOUND));
            comment.setAuthorCustomer(author);
        }

        ticket.setUpdatedAt(LocalDateTime.now());
        ticketRepository.save(ticket);

        return mapCommentToResponse(commentRepository.save(comment));
    }

    public List<TicketResponse> getAllTickets() {
        // Previously a caller without a station got every company's tickets (fail open).
        com.ikonex.ibs_api.security.SecurityUtils.DataScope scope =
                com.ikonex.ibs_api.security.SecurityUtils.currentDataScope();
        List<Ticket> tickets = switch (scope.level()) {
            case ALL -> ticketRepository.findAll();
            case COMPANY -> ticketRepository.findByCompanyId(scope.companyId());
            case STATION -> ticketRepository.findByStationIdAndCompanyId(scope.stationId(), scope.companyId());
            case NONE -> List.of();
        };
        if (callerIsCustomer()) {
            CustomerUser self = callerCustomer().orElse(null);
            tickets = tickets.stream().filter(ticket -> ownedBy(ticket, self)).toList();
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
        com.ikonex.ibs_api.security.SecurityUtils.DataScope scope =
                com.ikonex.ibs_api.security.SecurityUtils.currentDataScope();
        if (scope.isNone()) {
            return Page.empty(pageable);
        }
        String stationId = scope.stationId();   // null unless station-scoped
        String companyId = scope.companyId();   // null only for platform admins viewing all companies
        Specification<Ticket> spec = ticketSearchSpec(status, priority, assignedAgentId, customerId, routerId,
                startDate, endDate, stationId, companyId);
        if (callerIsCustomer()) {
            Long self = callerCustomer().map(CustomerUser::getIdxno).orElse(null);
            if (self == null) {
                return Page.empty(pageable);
            }
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.equal(root.get("customer").get("idxno"), self),
                    cb.equal(root.get("creatorCustomer").get("idxno"), self)));
        }
        return ticketRepository.findAll(spec, pageable)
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
        // counted inside the caller's company (and station, for station staff); a SYSADMIN with
        // no company selected counts every company
        com.ikonex.ibs_api.security.SecurityUtils.DataScope scope =
                com.ikonex.ibs_api.security.SecurityUtils.currentDataScope();
        if (scope.isNone() || callerIsCustomer()) {   // the counts are a staff figure
            return TicketMetricsResponse.builder().build();
        }
        LocalDateTime now = BusinessTime.nowEat();
        return TicketMetricsResponse.builder()
                .totalOpen(ticketRepository.count(inScope(scope, (root, cb) -> cb.equal(root.get("status"), TicketStatus.OPEN))))
                .inProgress(ticketRepository.count(inScope(scope, (root, cb) -> cb.equal(root.get("status"), TicketStatus.IN_PROGRESS))))
                .resolved(ticketRepository.count(inScope(scope, (root, cb) -> cb.equal(root.get("status"), TicketStatus.RESOLVED))))
                .escalated(ticketRepository.count(inScope(scope, (root, cb) -> cb.isTrue(root.get("isEscalated")))))
                .breachedSla(ticketRepository.count(inScope(scope, (root, cb) -> cb.and(
                        cb.not(root.get("status").in(TicketStatus.RESOLVED, TicketStatus.CLOSED)),
                        cb.lessThan(root.get("slaDeadline"), now)))))
                .build();
    }

    private Specification<Ticket> inScope(com.ikonex.ibs_api.security.SecurityUtils.DataScope scope,
                                          java.util.function.BiFunction<jakarta.persistence.criteria.Root<Ticket>,
                                                  jakarta.persistence.criteria.CriteriaBuilder,
                                                  jakarta.persistence.criteria.Predicate> condition) {
        return (root, query, cb) -> {
            List<jakarta.persistence.criteria.Predicate> predicates = new java.util.ArrayList<>();
            predicates.add(condition.apply(root, cb));
            if (scope.companyId() != null && !scope.companyId().isBlank()) {
                predicates.add(cb.equal(root.get("companyId"), scope.companyId()));
            }
            if (scope.stationId() != null && !scope.stationId().isBlank()) {
                predicates.add(cb.equal(root.get("stationId"), scope.stationId()));
            }
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
    }

    public TicketResponse getTicket(Long id) {
        return mapToResponse(findTicket(id));
    }

    public List<TicketCommentResponse> getComments(Long ticketId) {
        findTicket(ticketId);   // comments are read only through a ticket of the caller's company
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
        List<Ticket> saved = ticketRepository.saveAll(tickets);
        // Required so the scheduler's next page-0 query sees isEscalated=true and cannot reread the same batch.
        ticketRepository.flush();
        // the saved copies belong to this transaction, so their agent and customer can still be read
        for (Ticket ticket : saved) {
            alertStaff(com.ikonex.ibs_api.notification.staffalerts.TicketStaffAlerts::overdue, ticket);
        }
    }

    private String generateTicketNumber() {
        String datePart = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        Long sequence = ticketRepository.getNextTicketNumberSequence();
        return String.format("TKT-%s-%04d", datePart, sequence);
    }

    public TicketResponse mapToResponse(Ticket ticket) {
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

        if (ticket.getCustomer() == null || ticket.getCustomer().getUserid() == null) {
            return java.util.Optional.empty();
        }

        try {
            java.util.UUID customerUuid = java.util.UUID.fromString(ticket.getCustomer().getUserid());
            return pppoeAccountRepository.findByCustomerId(customerUuid).stream().findFirst();
        } catch (IllegalArgumentException ignored) {
            return java.util.Optional.empty();
        }
    }

    private void attachPppoeContext(Ticket ticket, PppoeAccount account) {
        ticket.setPppoeAccount(account);
        ticket.setPppoeUsername(account.getUsername());
        ticket.setPppoeRouterIp(account.getRouterIp());
        ticket.setPppoeAccountStatus(account.getStatus() != null ? account.getStatus().name() : null);
    }

    /** Tells the customer what happened to their ticket. Assignment to an agent is internal and not sent. */
    private void notifyStatusChange(Ticket ticket) {
        if (ticket.getCustomer() == null || ticket.getCustomer().getEmail() == null
                || ticket.getCustomer().getEmail().isBlank()) {
            return;
        }
        String update = switch (ticket.getStatus()) {
            case IN_PROGRESS -> "We are working on it now.";
            case RESOLVED -> "We have resolved it. If the problem is still there, reply or call us and we will reopen it.";
            case CLOSED -> "It is now closed.";
            case OPEN -> "It has been reopened and is waiting for an agent.";
            default -> null;
        };
        if (update == null) {
            return;
        }
        String subject = "Ticket " + ticket.getTicketNumber() + ": " + ticket.getStatus().name().replace('_', ' ').toLowerCase();
        String body = String.format("Dear %s,\n\nAn update on your ticket %s (%s).\n\n%s",
                ticket.getCustomer().getFullName(), ticket.getTicketNumber(), ticket.getTitle(), update);
        try {
            emailService.send(ticket.getCustomer().getEmail(), subject, body, false);
        } catch (RuntimeException e) {
            log.warn("Ticket {} status email not sent: {}", ticket.getTicketNumber(), e.getMessage());
        }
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
