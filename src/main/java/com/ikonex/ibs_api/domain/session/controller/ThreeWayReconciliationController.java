package com.ikonex.ibs_api.domain.session.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Optional;

@RequiresPermission(menu = "MENU-FINANCE-RECONCILIATION")
@RestController
@RequestMapping("/api/v1/finance/reconciliation")
@RequiredArgsConstructor
@Tag(name = "Three-Way Reconciliation", description = "Level 3 audit: Gateway Inflows vs Commercial Orders vs Delivered Service Bytes")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class ThreeWayReconciliationController {

    private final JdbcTemplate jdbcTemplate;
    private final com.ikonex.ibs_api.security.service.ScopedQueryService scopedQueryService;
    private final com.ikonex.ibs_api.platform.tenancy.TenantRegistry tenantRegistry;

    /** No company matches this id: an unknown company sees zero, never every company. */
    private static final java.util.UUID NO_COMPANY = new java.util.UUID(0L, 0L);

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ThreeWayReportResponse {
        private BigDecimal totalReceivedMpesa;
        private BigDecimal matchedOrdersValue;
        private BigDecimal serviceDeliveredValue;
        private BigDecimal disruptionCreditsValue;
        private BigDecimal unmatchedGatewayValue;
        private boolean isBalanced;
    }

    @GetMapping("/three-way")
    @Operation(summary = "Calculate 3-way variance report between Gateway, Ledger, and Service Delivery")
    public ResponseEntity<ApiResponse<ThreeWayReportResponse>> getThreeWayReport() {
        // The caller's company; a SYSADMIN with no company selected sees every company.
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        java.util.UUID tenant = scope == null ? null
                : java.util.Optional.ofNullable(tenantRegistry.getId(scope)).orElse(NO_COMPANY);
        String company = tenant == null ? "" : " AND tenant_id = ?";      // a fixed fragment, never caller input
        Object[] one = tenant == null ? new Object[0] : new Object[] {tenant};
        Object[] two = tenant == null ? new Object[0] : new Object[] {tenant, tenant};

        // Gateway inflows (from actual payment tables: trigger_payment + pppoe_payment)
        String paymentsSql = "SELECT COALESCE(SUM(amount), 0) FROM ("
                + " SELECT amount FROM trigger_payments WHERE issuccessfull = true AND status = 'COMPLETED'" + company
                + " UNION ALL"
                + " SELECT amount FROM pppoe_payments WHERE status = 'COMPLETED'" + company
                + " ) AS combined";
        BigDecimal totalMpesa = Optional.ofNullable(jdbcTemplate.queryForObject(paymentsSql, BigDecimal.class, two)).orElse(BigDecimal.ZERO);

        // Matched orders (from the same payment tables)
        BigDecimal matchedOrders = Optional.ofNullable(jdbcTemplate.queryForObject(paymentsSql, BigDecimal.class, two)).orElse(BigDecimal.ZERO);

        // Delivered service value (ledger postings to revenue accounts)
        // Note: amount < 0 for revenue credits (negative amount = revenue)
        String deliveredSql = "SELECT COALESCE(SUM(ABS(amount)), 0) FROM account_postings WHERE account_code IN ('4100', '4200', '4130', 'HOTSPOT_REVENUE', 'PPPOE_REVENUE') AND amount < 0" + company;
        BigDecimal delivered = Optional.ofNullable(jdbcTemplate.queryForObject(deliveredSql, BigDecimal.class, one)).orElse(BigDecimal.ZERO);

        // Disruption credits (not implemented yet, return 0)
        BigDecimal credits = BigDecimal.ZERO;

        BigDecimal unmatched = totalMpesa.subtract(matchedOrders);
        boolean balanced = totalMpesa.compareTo(delivered.add(credits).add(unmatched)) == 0;

        return ResponseFactory.success("Three-Way Report Generated", ThreeWayReportResponse.builder()
                .totalReceivedMpesa(totalMpesa)
                .matchedOrdersValue(matchedOrders)
                .serviceDeliveredValue(delivered)
                .disruptionCreditsValue(credits)
                .unmatchedGatewayValue(unmatched)
                .isBalanced(balanced)
                .build());
    }
}
