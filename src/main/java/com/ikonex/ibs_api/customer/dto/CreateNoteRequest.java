package com.ikonex.ibs_api.customer.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CreateNoteRequest {
    @NotBlank(message = "Note text is required")
    private String note;
}