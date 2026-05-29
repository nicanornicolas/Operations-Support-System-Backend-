package com.ikonex.ibs_api.tickets.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
@Schema(description = "Response object representing a comment on a ticket")
public class TicketCommentResponse {
    @Schema(description = "Internal unique identifier", example = "1")
    private Long idxno;

    @Schema(description = "Name of the person who wrote the comment", example = "Jane Smith")
    private String authorName;

    @Schema(description = "The comment text", example = "Technician is on the way to the site.")
    private String comment;

    @Schema(description = "Timestamp when the comment was created")
    private LocalDateTime createdAt;
}
