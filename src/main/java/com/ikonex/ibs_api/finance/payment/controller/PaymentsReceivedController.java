package com.ikonex.ibs_api.finance.payment.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.finance.payment.dto.PaymentsReceivedResponse;
import com.ikonex.ibs_api.finance.payment.service.PaymentsReceivedService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/finance/payments")
@RequiredArgsConstructor
@Tag(name = "Payments Received", description = "M-Pesa receipts traced to the payer and whether they got connected")
@SecurityRequirement(name = "bearerAuth")
// Read-only; 03 = staff / customer care desk. Company scope still applies.
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class PaymentsReceivedController {

    private final PaymentsReceivedService paymentsReceivedService;

    @GetMapping("/received")
    @RequiresPermission(menu = "FINANCE_TRANSACTIONS")
    @Operation(summary = "M-Pesa payments received (ledger 1110) with payer phone, receipt, package, router "
            + "and connection outcome; newest first, max 200 per page")
    public ResponseEntity<ApiResponse<PaymentsReceivedResponse>> received(
            Pageable pageable,
            @Parameter(description = "SYSADMIN may choose; other roles are pinned to their company")
            @RequestParam(required = false) String companyId,
            @Parameter(description = "Phone (any format), receipt, voucher, customer, package or router")
            @RequestParam(required = false) String search,
            @Parameter(description = "CONNECTED | CONNECTING | NOT_CONNECTED | COMPENSATED | NO_DEVICE | NOT_APPLICABLE | UNLINKED")
            @RequestParam(required = false) String connection) {
        return ResponseFactory.success("Payments retrieved successfully",
                paymentsReceivedService.list(pageable, companyId, search, connection));
    }
}
