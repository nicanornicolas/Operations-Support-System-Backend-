package com.ikonex.ibs_api.tickets.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.systemsetup.entity.SystemUser;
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
                .slaDeadline(LocalDateTime.now().plusHours(request.getPriority().getSlaHours()))
                .isEscalated(false)
                .build();

        if (request.getCreatorUserId() != null) {
            SystemUser creator = userRepository.findById(request.getCreatorUserId())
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

        SystemUser agent = userRepository.findById(agentId)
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
            SystemUser author = userRepository.findById(request.getAuthorUserId())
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
        return ticketRepository.findAll().stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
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
            ticket.setUpdatedAt(LocalDateTime.now());
            log.warn("Ticket {} has breached SLA and is now escalated.", ticket.getTicketNumber());
        }
        ticketRepository.saveAll(tickets);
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
                .createdAt(ticket.getCreatedAt())
                .updatedAt(ticket.getUpdatedAt())
                .slaDeadline(ticket.getSlaDeadline())
                .isEscalated(ticket.getIsEscalated())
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

    private void notifyTicketCreation(Ticket ticket) {
        if (ticket.getCustomer() != null && ticket.getCustomer().getEmail() != null) {
            String subject = "New Ticket Created: " + ticket.getTicketNumber();
            String body = String.format("Dear %s,\n\nYour ticket %s has been created successfully.\n\nTitle: %s\nPriority: %s\n\nWe will get back to you soon.",
                    ticket.getCustomer().getFullName(), ticket.getTicketNumber(), ticket.getTitle(), ticket.getPriority());
            emailService.send(ticket.getCustomer().getEmail(), subject, body, false);
        }
    }
}
