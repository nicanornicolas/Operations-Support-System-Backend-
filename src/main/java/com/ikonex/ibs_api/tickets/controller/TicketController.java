package com.ikonex.ibs_api.tickets.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import com.ikonex.ibs_api.tickets.dto.TicketCommentRequest;
import com.ikonex.ibs_api.tickets.dto.TicketCommentResponse;
import com.ikonex.ibs_api.tickets.dto.TicketRequest;
import com.ikonex.ibs_api.tickets.dto.TicketResponse;
import com.ikonex.ibs_api.tickets.dto.TicketMetricsResponse;
import com.ikonex.ibs_api.tickets.enums.TicketPriority;
import com.ikonex.ibs_api.tickets.enums.TicketStatus;
import com.ikonex.ibs_api.tickets.service.TicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RequiresPermission(menu = "CUSTOMERS_TICKETS")
@RestController
@RequestMapping("/api/v1/tickets")
@RequiredArgsConstructor
@Tag(name = "Tickets", description = "Support Ticket Management APIs")
public class TicketController {

    private final TicketService ticketService;
    private final AuditLogService auditLogService;
    private final JwtUtil jwtUtil;

    @PostMapping
    @Operation(summary = "Creates a new support ticket and assigns SLA based on priority",security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Ticket created successfully"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Invalid request data"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Customer or User not found")
    })
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TicketResponse>> createTicket(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token,
            @Valid @RequestBody TicketRequest request) {
        
        TicketResponse response = ticketService.createTicket(request);
        
        auditLogService.log(resolveUsername(token), AuditModules.TICKETS, AuditModules.Sub.TICKET_CREATE, 
                            AuditModules.Action.POST, "Created ticket: " + response.getTicketNumber(), 
                            "/api/v1/tickets", true);
        
        return ResponseFactory.success("Ticket created successfully", response);
    }

    @GetMapping
    @Operation(summary = "Retrieves all support tickets in the system",security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Tickets retrieved successfully")
    })
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<List<TicketResponse>>> getAllTickets(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token) {
        List<TicketResponse> response = ticketService.getAllTickets();
        
        auditLogService.log(resolveUsername(token), AuditModules.TICKETS, AuditModules.Sub.TICKET_VIEW, 
                            AuditModules.Action.GET, "Fetched all tickets", 
                            "/api/v1/tickets", true);
        
        return ResponseFactory.success("Tickets retrieved successfully", response);
    }

    @GetMapping("/search")
    @Operation(summary = "Search tickets with advanced filters, pagination, and sorting",security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<Page<TicketResponse>>> searchTickets(
            @RequestParam(required = false) TicketStatus status,
            @RequestParam(required = false) TicketPriority priority,
            @RequestParam(required = false) Long assignedAgentId,
            @RequestParam(required = false) Long customerId,
            @RequestParam(required = false) Long routerId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate,
            Pageable pageable) {
        return ResponseFactory.success("Tickets retrieved successfully",
                ticketService.searchTickets(status, priority, assignedAgentId, customerId, routerId, startDate, endDate, pageable));
    }

    @GetMapping("/metrics")
    @Operation(summary = "Get ticket metrics dashboard data",security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TicketMetricsResponse>> getTicketMetrics() {
        return ResponseFactory.success("Ticket metrics retrieved successfully", ticketService.getTicketMetrics());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Retrieves a single ticket by its internal ID",security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Ticket retrieved successfully"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Ticket not found")
    })
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TicketResponse>> getTicket(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable Long id) {
        
        TicketResponse response = ticketService.getTicket(id);
        
        auditLogService.log(resolveUsername(token), AuditModules.TICKETS, AuditModules.Sub.TICKET_VIEW, 
                            AuditModules.Action.GET, "Fetched ticket: " + response.getTicketNumber(), 
                            "/api/v1/tickets/" + id, true);
        
        return ResponseFactory.success("Ticket retrieved successfully", response);
    }

    @PatchMapping("/{id}/assign/{agentId}")
    @Operation(summary = "Assigns an existing ticket to a support agent" ,security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Ticket assigned successfully"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Ticket is not in OPEN status"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Ticket or Agent not found")
    })
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TicketResponse>> assignTicket(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable Long id, 
            @PathVariable Long agentId) {
        
        TicketResponse response = ticketService.assignTicket(id, agentId);
        
        auditLogService.log(resolveUsername(token), AuditModules.TICKETS, AuditModules.Sub.TICKET_ASSIGN, 
                            AuditModules.Action.PATCH, "Assigned ticket " + response.getTicketNumber() + " to agent " + agentId, 
                            "/api/v1/tickets/" + id + "/assign/" + agentId, true);
        
        return ResponseFactory.success("Ticket assigned successfully", response);
    }

    @PatchMapping("/{id}/status")
    @Operation(summary = "Updates the status of a ticket following the strict workflow",security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Ticket status updated successfully"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Invalid status transition or ticket closed"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Ticket not found")
    })
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TicketResponse>> updateStatus(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable Long id, 
            @RequestParam TicketStatus status) {
        
        TicketResponse response = ticketService.updateStatus(id, status);
        
        auditLogService.log(resolveUsername(token), AuditModules.TICKETS, AuditModules.Sub.TICKET_STATUS_UPDATE, 
                            AuditModules.Action.PATCH, "Updated status of ticket " + response.getTicketNumber() + " to " + status, 
                            "/api/v1/tickets/" + id + "/status", true);
        
        return ResponseFactory.success("Ticket status updated successfully", response);
    }

    @PostMapping("/{id}/comments")
    @Operation(summary = "Adds a comment or internal note to a ticket" ,security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Comment added successfully"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Ticket is closed"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Ticket or Author not found")
    })
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TicketCommentResponse>> addComment(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable Long id, 
            @Valid @RequestBody TicketCommentRequest request) {
        
        TicketCommentResponse response = ticketService.addComment(id, request);
        
        auditLogService.log(resolveUsername(token), AuditModules.TICKETS, AuditModules.Sub.TICKET_COMMENT, 
                            AuditModules.Action.POST, "Added comment to ticket ID: " + id, 
                            "/api/v1/tickets/" + id + "/comments", true);
        
        return ResponseFactory.success("Comment added successfully", response);
    }

    @GetMapping("/{id}/comments")
    @Operation(summary = "Retrieves all comments associated with a specific ticket" ,security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Comments retrieved successfully")
    })
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<List<TicketCommentResponse>>> getComments(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable Long id) {
        
        List<TicketCommentResponse> response = ticketService.getComments(id);
        
        auditLogService.log(resolveUsername(token), AuditModules.TICKETS, AuditModules.Sub.TICKET_VIEW, 
                            AuditModules.Action.GET, "Fetched comments for ticket ID: " + id, 
                            "/api/v1/tickets/" + id + "/comments", true);
        
        return ResponseFactory.success("Comments retrieved successfully", response);
    }

    private String resolveUsername(String token) {
        if (token != null && token.startsWith("Bearer ")) {
            String jwt = token.substring(7);
            if (jwtUtil.isTokenValid(jwt)) {
                return jwtUtil.extractUsername(jwt);
            }
        }
        return "Anonymous";
    }
}
