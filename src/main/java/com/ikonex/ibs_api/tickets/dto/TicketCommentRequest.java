package com.ikonex.ibs_api.tickets.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "Request object for adding a comment to a ticket")
public class TicketCommentRequest {

    @NotBlank(message = "Comment is required")
    @Schema(description = "The comment text", example = "Technician is on the way to the site.")
    private String comment;

    @Schema(description = "ID of the staff user adding the comment", example = "2")
    private Long authorUserId;

    @Schema(description = "ID of the customer adding the comment", example = "101")
    private Long authorCustomerId;
}
