package com.ikonex.ibs_api.finance.refund.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.finance.refund.dto.RefundRequest;
import com.ikonex.ibs_api.finance.refund.dto.RefundView;
import com.ikonex.ibs_api.finance.refund.service.RefundService;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Refunds against hotspot (incl. TV) and PPPoE payments. Company staff with access to
 * Payments work inside their own company; a SYSADMIN must have a company selected.
 */
@RestController
@RequestMapping("/api/v1/finance/refunds")
@RequiredArgsConstructor
public class RefundController {

    private final RefundService refundService;

    @GetMapping
    @RequiresPermission(menu = "nav-finance_billing_payments", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','01','02','03')")
    public ResponseEntity<ApiResponse<List<RefundView>>> list() {
        return ResponseFactory.success("Refunds retrieved", refundService.list());
    }

    @PostMapping
    @RequiresPermission(menu = "nav-finance_billing_payments", action = Action.CREATE)
    @PreAuthorize("hasAnyRole('SYSADMIN','01','02','03')")
    public ResponseEntity<ApiResponse<RefundView>> request(@Valid @RequestBody RefundRequest request) {
        return ResponseFactory.success("Refund recorded", refundService.request(request));
    }

    /** States that the money went back to the customer; posts the refund to the ledger. */
    @PostMapping("/{refundId}/process")
    @RequiresPermission(menu = "nav-finance_billing_payments", action = Action.EDIT)
    @PreAuthorize("hasAnyRole('SYSADMIN','01','02')")
    public ResponseEntity<ApiResponse<RefundView>> process(@PathVariable UUID refundId) {
        return ResponseFactory.success("Refund processed and posted to the ledger", refundService.process(refundId));
    }
}
