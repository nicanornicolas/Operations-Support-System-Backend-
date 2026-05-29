package com.ikonex.ibs_api.tickets.dto;

import com.ikonex.ibs_api.tickets.enums.TicketPriority;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
@Schema(description = "Request object for creating a new support ticket")
public class TicketRequest {

    @NotBlank(message = "Title is required")
    @Schema(description = "Short summary of the issue", example = "Unable to connect to PPPoE")
    private String title;

    @NotBlank(message = "Description is required")
    @Schema(description = "Detailed description of the problem", example = "Customer reports authentication failure on router R-01")
    private String description;

    @NotNull(message = "Priority is required")
    @Schema(description = "Ticket priority level", example = "HIGH")
    private TicketPriority priority;

    @Schema(description = "ID of the affected customer", example = "101")
    private Long customerId;

    @Schema(description = "ID of the affected router", example = "50")
    private Long routerId;

    @Schema(description = "ID of the staff user creating the ticket", example = "1")
    private Long creatorUserId;

    @Schema(description = "ID of the customer creating the ticket (for self-service)", example = "101")
    private Long creatorCustomerId;
}
