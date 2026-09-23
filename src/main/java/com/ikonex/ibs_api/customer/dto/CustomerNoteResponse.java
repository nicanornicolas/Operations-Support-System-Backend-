package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class CustomerNoteResponse {
    private Long id;
    private Long customerIdxno;
    private String authorUsername;
    private String note;
    private LocalDateTime createdAt;
}