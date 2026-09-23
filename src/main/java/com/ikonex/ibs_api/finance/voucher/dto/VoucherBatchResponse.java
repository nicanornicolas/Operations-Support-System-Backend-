package com.ikonex.ibs_api.finance.voucher.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
public class VoucherBatchResponse {

    private UUID batchId;

    private String batchNumber;

    private String packageName;

    private Integer quantity;

    private BigDecimal unitPrice;

    private BigDecimal totalValue;

    private String channel;

    private String status;

    private String codePrefix;

    private Integer codeLength;

    private String createdByUsername;

    private LocalDateTime createdAt;

    private List<String> codes;
}