package com.ikonex.ibs_api.finance.payment.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;
import org.springframework.data.domain.Page;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@Builder
public class PaymentsReceivedResponse {

    private Kpis kpis;

    private Page<PaymentReceivedDTO> payments;

    @Schema(description = "Company scope the rows and KPIs were computed for; null = all companies (SYSADMIN).")
    private String companyId;

    private Instant generatedAt;

    @Data
    @Builder
    @Schema(description = "Over every M-Pesa receipt in the company scope, independent of search, filter and page. "
            + "Day/week/month boundaries are Africa/Nairobi calendar periods (week starts Monday).")
    public static class Kpis {
        @DecimalString
        private BigDecimal today;
        @DecimalString
        private BigDecimal thisWeek;
        @DecimalString
        private BigDecimal thisMonth;
        @DecimalString
        private BigDecimal total;
        private long paymentCount;
        @Schema(description = "Payments whose customer paid but never got connected and was not compensated.")
        private long notConnectedCount;
        private long compensatedCount;
        private String currency;
    }
}
