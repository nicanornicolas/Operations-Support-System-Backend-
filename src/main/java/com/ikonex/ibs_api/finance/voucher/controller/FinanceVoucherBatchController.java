package com.ikonex.ibs_api.finance.voucher.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.finance.voucher.dto.GenerateVoucherBatchRequest;
import com.ikonex.ibs_api.finance.voucher.dto.VoucherBatchResponse;
import com.ikonex.ibs_api.finance.voucher.dto.VoucherBatchSummaryResponse;
import com.ikonex.ibs_api.finance.voucher.entity.VoucherBatch;
import com.ikonex.ibs_api.finance.voucher.service.VoucherBatchService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse;
import com.ikonex.ibs_api.systemsetup.dto.PackageCatalogDocs;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import com.ikonex.ibs_api.systemsetup.service.NetPackageGuard;
import com.ikonex.ibs_api.systemsetup.service.NetPackageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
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

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/finance/voucher-batches")
@RequiredArgsConstructor
@Tag(name = "Finance Voucher Batches", description = "Voucher batch ledger minted through the proven hotspot RADIUS path")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
@RequiresPermission(menu = "FINANCE_VOUCHERS")
public class FinanceVoucherBatchController {

    public static final String IDEMPOTENT_REPLAY_HEADER = "Idempotent-Replayed";

    private final VoucherBatchService voucherBatchService;
    private final ScopedQueryService scopedQueryService;
    private final AuditLogService auditLogService;
    private final NetPackageService netPackageService;
    private final com.ikonex.ibs_api.systemsetup.service.PackageRouterService packageRouterService;

    @GetMapping("/packages")
    @Operation(summary = "Packages a voucher batch can be minted for",
            description = """
                    The caller's company's active and approved HOTSPOT and TV packages (SYSADMIN: the selected
                    company, or every company), cheapest first; serviceType tells them apart. These are the packages
                    POST accepts; an empty list means no package of the company is both active and approved.
                    A TV voucher is redeemed on the TV portal, or by staff at POST /api/v1/tv/vouchers/redeem.""")
    public ResponseEntity<ApiResponse<List<NetPackageResponse>>> mintablePackages(
            @org.springframework.web.bind.annotation.RequestParam(required = false) Long deviceId) {
        // with a router named, only the packages sold on that router (the ones POST will accept for it)
        return ResponseFactory.success("Mintable packages loaded successfully",
                packageRouterService.offeredOn(netPackageService.getSellable(
                        NetPackageGuard.Product.HOTSPOT, NetPackageGuard.Product.TV), deviceId));
    }

    @PostMapping
    @Operation(summary = "Mint a paid voucher batch (sessions + GL at sale)",
            description = """
                    Tenant: JWT company (a different body companyId is 403). SYSADMIN: tenant context, else body
                    companyId, else 400 COMPANY_CONTEXT_REQUIRED. Package guard as for /hotspot/vouchers/create
                    (404 PACKAGE_NOT_FOUND, 422 PACKAGE_NOT_SELLABLE_FOR_PRODUCT, 409 PACKAGE_INACTIVE,
                    409 PACKAGE_NOT_APPROVED); router: 400 NO_ROUTER_IN_SCOPE.
                    Optional Idempotency-Key header: a retry with the same key and body returns the original batch
                    (201 + Idempotent-Replayed: true), mints nothing and posts no GL; a different body is
                    422 IDEMPOTENCY_KEY_REUSED; a concurrent duplicate is 409 IDEMPOTENCY_KEY_IN_PROGRESS.
                    Without an Idempotency-Key, an identical batch (company, package, quantity, unit price, operator)
                    within 60 s is 409 POSSIBLE_DUPLICATE_BATCH; resend with an Idempotency-Key or confirmDuplicate=true.
                    Optional expectedUnitPrice: a changed server price is 409 PACKAGE_CHANGED (data.serverUnitPrice).
                    Response carries codes and sessionBatchId (= voucherBatchId of the minted vouchers).

                    """ + PackageCatalogDocs.SOURCE_OF_TRUTH)
    public ResponseEntity<ApiResponse<VoucherBatchResponse>> generateBatch(
            @RequestHeader(value = "Authorization", required = false) String token,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody GenerateVoucherBatchRequest request) {
        String operator = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername();
        String companyScope = resolveCompanyScope(request.getCompanyId());
        VoucherBatchService.GenerateResult result = generateWithBatchNumberRetry(request, operator, companyScope, idempotencyKey);
        VoucherBatchResponse response = result.batch();
        if (result.replayed()) {
            return ResponseEntity.status(201)
                    .header(IDEMPOTENT_REPLAY_HEADER, "true")
                    .body(ResponseFactory.created("Voucher batch already created for this Idempotency-Key", response)
                            .getBody());
        }
        auditLogService.log(token, AuditModules.FINANCE, "VOUCHER_BATCH", AuditModules.Action.POST,
                "Minted voucher batch " + response.getBatchNumber() + " (" + response.getQuantity() + " codes)",
                "/api/v1/finance/voucher-batches");
        return ResponseFactory.created("Voucher batch created successfully", response);
    }

    @GetMapping
    @Operation(summary = "Page voucher batches with RLS",
            description = "Spring Page of VoucherBatchResponse. Scope: JWT company for non-SYSADMIN (another companyId "
                    + "is 403); SYSADMIN: tenant context, else companyId filter, else all tenants. "
                    + "mintedCount/redeemedCount come from the linked vouchers (null for legacy batches).")
    public ResponseEntity<ApiResponse<Page<VoucherBatchResponse>>> getBatches(
            @RequestParam(required = false) String companyId,
            Pageable pageable) {
        return ResponseFactory.success("Voucher batches retrieved successfully",
                voucherBatchService.pageBatches(scopeSpec(companyId), pageable));
    }

    @GetMapping("/summary")
    @Operation(summary = "Voucher batch ledger totals",
            description = "Totals over ACTIVE batches in the same scope as the list: batches, vouchers "
                    + "(sum of quantity), totalValue (KES decimal string, the amount posted to GL at sale).")
    public ResponseEntity<ApiResponse<VoucherBatchSummaryResponse>> getSummary(
            @RequestParam(required = false) String companyId) {
        return ResponseFactory.success("Voucher batch summary loaded",
                voucherBatchService.summarize(resolveCompanyScope(companyId)));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a single voucher batch",
            description = "404 when the batch does not exist or belongs to another tenant.")
    public ResponseEntity<ApiResponse<VoucherBatchResponse>> getBatch(@PathVariable UUID id) {
        return ResponseFactory.success("Voucher batch retrieved successfully",
                voucherBatchService.getBatch(id, scopeSpec(null)));
    }

    static final int BATCH_NUMBER_ATTEMPTS = 3;

    /**
     * The batch number is pre-checked for uniqueness, but two concurrent mints can
     * still pick the same one. The loser's transaction is rolled back entirely (no
     * sessions, no GL, no idempotency claim), so re-running the whole request in a
     * fresh transaction is safe. Bounded to {@link #BATCH_NUMBER_ATTEMPTS}.
     */
    VoucherBatchService.GenerateResult generateWithBatchNumberRetry(GenerateVoucherBatchRequest request, String operator,
                                                                    String companyScope, String idempotencyKey) {
        for (int attempt = 1; ; attempt++) {
            try {
                return voucherBatchService.generateBatch(request, operator, companyScope, idempotencyKey);
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                boolean batchNumberClash = String.valueOf(e.getMostSpecificCause().getMessage())
                        .contains("voucher_batches_batch_number_key");
                if (!batchNumberClash || attempt >= BATCH_NUMBER_ATTEMPTS) {
                    throw e;
                }
            }
        }
    }

    /** Mint scope: non-SYSADMIN → JWT company (403 on mismatch); SYSADMIN → context, else body companyId. */
    private String resolveCompanyScope(String requestedCompanyId) {
        String requested = blankToNull(requestedCompanyId);
        String scope = scopedQueryService.resolveEffectiveCompanyScope(requested);
        // resolveEffectiveCompanyScope only returns null for SYSADMIN without a tenant context.
        return scope != null ? scope : requested;
    }

    /** RLS spec plus, for SYSADMIN without a tenant context, an optional explicit company filter. */
    private Specification<VoucherBatch> scopeSpec(String companyId) {
        String requested = blankToNull(companyId);
        Specification<VoucherBatch> rls = scopedQueryService.buildScopeSpecification(requested, null);
        String effective = scopedQueryService.resolveEffectiveCompanyScope(requested);
        if (effective == null && requested != null) {
            return rls.and((root, q, cb) -> cb.equal(root.get("companyId"), requested));
        }
        return rls;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
