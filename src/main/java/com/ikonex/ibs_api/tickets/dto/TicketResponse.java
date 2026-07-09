package com.ikonex.ibs_api.tickets.dto;

import com.ikonex.ibs_api.tickets.enums.TicketPriority;
import com.ikonex.ibs_api.tickets.enums.TicketStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@Schema(description = "Response object representing a support ticket")
public class TicketResponse {
    @Schema(description = "Internal unique identifier", example = "1")
    private Long idxno;

    @Schema(description = "Business unique ticket number", example = "TKT-20260527-0001")
    private String ticketNumber;

    @Schema(description = "Ticket title", example = "Unable to connect to PPPoE")
    private String title;

    @Schema(description = "Ticket description", example = "Customer reports authentication failure on router R-01")
    private String description;

    @Schema(description = "Current ticket status", example = "OPEN")
    private TicketStatus status;

    @Schema(description = "Ticket priority", example = "HIGH")
    private TicketPriority priority;

    @Schema(description = "Name of the affected customer", example = "John Doe")
    private String customerName;

    @Schema(description = "Name of the assigned support agent", example = "Jane Smith")
    private String assignedAgentName;

    @Schema(description = "Name of the person who created the ticket", example = "System Admin")
    private String creatorName;

    @Schema(description = "Linked PPPoE account ID")
    private UUID pppoeAccountId;

    @Schema(description = "PPPoE username attached to the ticket")
    private String pppoeUsername;

    @Schema(description = "Router IP mapped to the PPPoE account")
    private String pppoeRouterIp;

    @Schema(description = "NetworkDevice ID mapped to the PPPoE account")
    private Long pppoeNetworkDeviceId;

    @Schema(description = "PPPoE account status at ticket creation")
    private String pppoeAccountStatus;

    @Schema(description = "Timestamp when the ticket was created")
    private LocalDateTime createdAt;

    @Schema(description = "Timestamp when the ticket was last updated")
    private LocalDateTime updatedAt;

    @Schema(description = "SLA deadline for resolution")
    private LocalDateTime slaDeadline;

    @Schema(description = "Flag indicating if the ticket has breached SLA and been escalated")
    private Boolean isEscalated;

    @Schema(description = "Station ID for multi-tenant isolation")
    private String stationId;

    @Schema(description = "Company ID for multi-tenant isolation")
    private String companyId;
}
