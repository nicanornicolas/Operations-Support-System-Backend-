package com.ikonex.ibs_api.finance.invoice.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.finance.invoice.dto.InvoiceResponse;
import com.ikonex.ibs_api.finance.invoice.dto.InvoiceSummary;
import com.ikonex.ibs_api.finance.invoice.dto.ManualInvoiceRequest;
import com.ikonex.ibs_api.finance.invoice.service.InvoiceService;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/finance/invoices")
@RequiredArgsConstructor
@Tag(name = "Finance Invoices", description = "Pro-forma invoice ledger (document-only, no AR GL)")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class FinanceInvoiceController {

    private final InvoiceService invoiceService;
    private final AuditLogService auditLogService;

    @GetMapping
    @RequiresPermission(menu = "FINANCE_INVOICES")
    @Operation(summary = "Page invoices with RLS and optional status filter")
    public ResponseEntity<ApiResponse<Page<InvoiceResponse>>> getInvoices(
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String status,
            Pageable pageable) {
        return ResponseFactory.success("Invoices retrieved successfully",
                invoiceService.pageInvoices(companyId, status, pageable));
    }

    @GetMapping("/summary")
    @RequiresPermission(menu = "FINANCE_INVOICES")
    @Operation(summary = "Invoice KPI summary")
    public ResponseEntity<ApiResponse<InvoiceSummary>> getSummary(@RequestParam(required = false) String companyId) {
        return ResponseFactory.success("Invoice summary retrieved successfully",
                invoiceService.getSummary(companyId));
    }

    @GetMapping("/{id}")
    @RequiresPermission(menu = "FINANCE_INVOICES")
    @Operation(summary = "Get a single invoice")
    public ResponseEntity<ApiResponse<InvoiceResponse>> getInvoice(@PathVariable Long id) {
        return ResponseFactory.success("Invoice retrieved successfully", invoiceService.getInvoice(id));
    }

    @PostMapping
    @RequiresPermission(menu = "FINANCE_INVOICES")
    @Operation(summary = "Create a manual pro-forma invoice")
    public ResponseEntity<ApiResponse<InvoiceResponse>> createInvoice(
            @RequestHeader(value = "Authorization", required = false) String token,
            @RequestBody ManualInvoiceRequest request) {
        InvoiceResponse response = invoiceService.createInvoice(request);
        auditLogService.log(token, AuditModules.FINANCE, "INVOICE", AuditModules.Action.POST,
                "Created invoice " + response.getInvoiceNumber(), "/api/v1/finance/invoices");
        return ResponseFactory.created("Invoice created successfully", response);
    }

    @PostMapping("/{id}/paid")
    @RequiresPermission(menu = "FINANCE_INVOICES", action = Action.EDIT)
    @Operation(summary = "Mark an invoice as PAID (document-level only)")
    public ResponseEntity<ApiResponse<InvoiceResponse>> markPaid(
            @RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, String> body) {
        String reference = body != null ? body.get("paymentReference") : null;
        InvoiceResponse response = invoiceService.markPaid(id, reference);
        auditLogService.log(token, AuditModules.FINANCE, "INVOICE", AuditModules.Action.POST,
                "Marked invoice " + response.getInvoiceNumber() + " PAID", "/api/v1/finance/invoices/" + id + "/paid");
        return ResponseFactory.success("Invoice marked as paid", response);
    }
}