package com.ikonex.ibs_api.finance.voucher.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.finance.voucher.dto.GenerateVoucherBatchRequest;
import com.ikonex.ibs_api.finance.voucher.dto.VoucherBatchResponse;
import com.ikonex.ibs_api.finance.voucher.dto.VoucherBatchSummaryResponse;
import com.ikonex.ibs_api.finance.voucher.entity.VoucherBatch;
import com.ikonex.ibs_api.finance.voucher.repository.VoucherBatchRepository;
import com.ikonex.ibs_api.networkdevice.dto.ManualVoucherRequest;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.networkdevice.service.VoucherIdempotencyService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.service.NetPackageGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
@RequiredArgsConstructor
public class VoucherBatchService {

    private static final DateTimeFormatter YEAR_FORMAT = DateTimeFormatter.ofPattern("yyyy");
    private static final Set<String> ALLOWED_CHANNELS = Set.of("CASH", "BANK_TRANSFER");
    private static final int MAX_QUANTITY = 500;
    public static final long DUPLICATE_WINDOW_SECONDS = 60;
    public static final String POSSIBLE_DUPLICATE_BATCH = "POSSIBLE_DUPLICATE_BATCH";

    /** Optional so the unit tests that build this service by hand need not supply it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.domain.platformfee.FeeSuspensionGuard feeSuspensionGuard;

    private final VoucherBatchRepository voucherBatchRepository;
    private final HotspotSessionService hotspotSessionService;
    private final HotspotSessionRepository hotspotSessionRepository;
    private final AccountingService accountingService;
    private final NetPackageGuard netPackageGuard;
    private final VoucherIdempotencyService voucherIdempotencyService;
    private final com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository networkDeviceRepository;

    /** {@code replayed == true}: an Idempotency-Key matched; nothing was minted or posted. */
    public record GenerateResult(VoucherBatchResponse batch, boolean replayed) {
    }

    /** Backward-compatible entry point without an Idempotency-Key. */
    @Transactional
    public VoucherBatchResponse generateBatch(GenerateVoucherBatchRequest request, String operatorUsername, String companyScope) {
        return generateBatch(request, operatorUsername, companyScope, null).batch();
    }

    /**
     * Mints a paid batch: guard package → mint sessions (same RADIUS path as the
     * hotspot endpoint) → ledger row linked by session_batch_id → GL at sale.
     * All in one transaction; with an Idempotency-Key a retry returns the
     * original batch and posts nothing.
     */
    @Transactional
    public GenerateResult generateBatch(GenerateVoucherBatchRequest request, String operatorUsername,
                                        String requestedCompanyScope, String idempotencyKey) {
        // SYSADMIN in the all-companies view: the chosen router names the tenant.
        String companyScope = companyFromRouterIfUnscoped(requestedCompanyScope, request.getDeviceId());
        if (companyScope == null || companyScope.isBlank()) {
            throw new CodedApiException(HotspotSessionService.COMPANY_CONTEXT_REQUIRED,
                    "Select a company (companyId or tenant context) before minting a voucher batch",
                    HttpStatus.BAD_REQUEST);
        }
        // vouchers are sales made ahead: none are minted where sales are suspended for unpaid system fees
        if (feeSuspensionGuard != null) {
            feeSuspensionGuard.requireStaffSaleAllowed(request.getDeviceId(), companyScope);
        }
        String channel = normalizeChannel(request.getChannel());
        int quantity = clampQuantity(request.getQuantity());
        int codeLength = normalizeCodeLength(request.getCodeLength());
        String codePrefix = request.getCodePrefix() != null && !request.getCodePrefix().isBlank()
                ? request.getCodePrefix().trim().toUpperCase() : null;

        Optional<String> key = voucherIdempotencyService.normalizeKey(idempotencyKey);
        VoucherIdempotencyService.Claim claim = null;
        if (key.isPresent()) {
            String requestHash = VoucherIdempotencyService.hash(request.getPackageId(), quantity, codePrefix,
                    codeLength, channel, request.getStationId(), companyScope,
                    NetPackageGuard.priceKey(request.getExpectedUnitPrice()), request.getDeviceId());
            claim = voucherIdempotencyService.claim(companyScope,
                    VoucherIdempotencyService.ENDPOINT_FINANCE_BATCH, key.get(), requestHash);
            if (claim.replay()) {
                VoucherBatch original = voucherBatchRepository.findById(claim.row().getFinanceBatchId())
                        .filter(b -> companyScope.equals(b.getCompanyId()))
                        .orElseThrow(() -> new ApiException("Voucher batch not found for this Idempotency-Key",
                                HttpStatus.NOT_FOUND));
                return new GenerateResult(toResponse(original, codesOf(original), redemptionCounts(List.of(original))), true);
            }
        }

        // #12/#17: a HOTSPOT or TV package of this tenant, active and approved.
        NetPackage pkg = netPackageGuard.requireSellable(request.getPackageId(), companyScope,
                NetPackageGuard.Product.HOTSPOT, NetPackageGuard.Product.TV);
        boolean tv = NetPackageGuard.productOf(pkg) == NetPackageGuard.Product.TV;
        // TV time is TV revenue, as for a TV purchase over M-Pesa
        String revenueAccount = tv ? "4130" : "4100";
        netPackageGuard.requireUnitPrice(pkg, request.getExpectedUnitPrice());
        BigDecimal serverUnitPrice = pkg.getPrice() != null && pkg.getPrice().signum() > 0 ? pkg.getPrice() : BigDecimal.ZERO;

        // Critic #6: the UI does not send Idempotency-Key yet, and this endpoint posts GL.
        // Without a key, an identical batch by the same operator in the last 60 s is
        // treated as a double submit unless the client confirms it. The advisory lock
        // makes the check atomic: a concurrent double click waits here until the first
        // mint commits, then sees its row and gets 409.
        if (key.isEmpty() && !Boolean.TRUE.equals(request.getConfirmDuplicate())) {
            voucherBatchRepository.lockMintShape(String.join("|", "voucher-mint", companyScope,
                    String.valueOf(pkg.getIdxno()), String.valueOf(quantity), serverUnitPrice.toPlainString(),
                    String.valueOf(operatorUsername)));
        }
        if (key.isEmpty() && !Boolean.TRUE.equals(request.getConfirmDuplicate())
                && voucherBatchRepository.existsByCompanyIdAndPackageIdAndQuantityAndUnitPriceAndCreatedByUsernameAndCreatedAtAfter(
                        companyScope, pkg.getIdxno(), quantity, serverUnitPrice, operatorUsername,
                        BusinessTime.nowEat().minusSeconds(DUPLICATE_WINDOW_SECONDS))) {
            throw new CodedApiException(POSSIBLE_DUPLICATE_BATCH,
                    "An identical voucher batch was created less than " + DUPLICATE_WINDOW_SECONDS
                            + " seconds ago. Retry with an Idempotency-Key, or set confirmDuplicate=true to mint another.",
                    HttpStatus.CONFLICT);
        }

        List<String> codes = hotspotSessionService.generateVoucherCodes(quantity, codePrefix, codeLength);

        ManualVoucherRequest mintRequest = new ManualVoucherRequest();
        mintRequest.setPackageId(pkg.getIdxno());
        mintRequest.setCount(quantity);
        mintRequest.setStationId(request.getStationId());
        mintRequest.setCompanyId(companyScope);
        mintRequest.setDeviceId(request.getDeviceId());
        mintRequest.setVoucherType("PAID");
        List<HotspotSession> sessions = hotspotSessionService.createManualVouchers(mintRequest, codes);

        boolean hasPrice = pkg.getPrice() != null && pkg.getPrice().signum() > 0;
        BigDecimal unitPrice = hasPrice ? pkg.getPrice() : BigDecimal.ZERO;
        BigDecimal totalValue = hasPrice ? unitPrice.multiply(BigDecimal.valueOf(quantity)) : BigDecimal.ZERO;

        VoucherBatch batch = VoucherBatch.builder()
                .batchNumber(generateBatchNumber(companyScope))
                .companyId(companyScope)
                .stationId(sessions.isEmpty() ? request.getStationId() : sessions.get(0).getStationId())
                .sessionBatchId(sessions.isEmpty() ? null : sessions.get(0).getVoucherBatchId())
                .packageId(pkg.getIdxno())
                .packageName(pkg.getPackageName())
                .quantity(quantity)
                .unitPrice(unitPrice)
                .totalValue(totalValue)
                .codePrefix(codePrefix)
                .codeLength(codeLength)
                .channel(channel)
                .status("ACTIVE")
                .createdByUsername(operatorUsername)
                .build();
        // saveAndFlush: a batch_number unique-race surfaces here, rolls the whole mint
        // back, and the controller retries the request in a fresh transaction.
        VoucherBatch saved = voucherBatchRepository.saveAndFlush(batch);

        if (hasPrice && !sessions.isEmpty()) {
            Long routerId = sessions.get(0).getDevice() != null ? sessions.get(0).getDevice().getId() : null;
            Long stationId = parseLong(sessions.get(0).getStationId());
            FinancialDimensions dimensions = FinancialDimensions.builder()
                    .companyId(companyScope)
                    .stationId(stationId)
                    .routerId(routerId)
                    .serviceType(tv ? "TV" : "HOTSPOT")
                    .packageId(pkg.getIdxno())
                    .transactionId(saved.getId())
                    .build();
            accountingService.postManualPayment(
                    saved.getId(),
                    "MANUAL_VOUCHER",
                    totalValue,
                    dimensions,
                    channel.equals("BANK_TRANSFER") ? "1120" : "1130",
                    revenueAccount);
            log.info("[VOUCHER-BATCH] Posted GL for batch {} — Dr {} / Cr {}, value {}",
                    saved.getBatchNumber(), channel.equals("BANK_TRANSFER") ? "1120" : "1130", revenueAccount, totalValue);
        } else {
            log.info("[VOUCHER-BATCH] No GL posted for batch {} — package {} has no price (or no sessions minted)",
                    saved.getBatchNumber(), pkg.getPackageName());
        }

        if (claim != null) {
            voucherIdempotencyService.complete(claim.row(), saved.getSessionBatchId(), saved.getId());
        }

        Map<String, long[]> counts = new HashMap<>();
        if (saved.getSessionBatchId() != null) {
            counts.put(saved.getSessionBatchId(), new long[] {sessions.size(), 0L});
        }
        return new GenerateResult(toResponse(saved, codes, counts), false);
    }

    @Transactional(readOnly = true)
    public Page<VoucherBatchResponse> pageBatches(Specification<VoucherBatch> rlsSpec, Pageable pageable) {
        Page<VoucherBatch> page = voucherBatchRepository.findAll(rlsSpec, pageable);
        Map<String, long[]> counts = redemptionCounts(page.getContent());
        return page.map(b -> toResponse(b, null, counts));
    }

    /**
     * Single batch, inside the caller's RLS scope: a batch of another tenant is 404
     * (same as a missing id), never readable by UUID guessing.
     */
    @Transactional(readOnly = true)
    public VoucherBatchResponse getBatch(UUID id, Specification<VoucherBatch> rlsSpec) {
        Specification<VoucherBatch> byId = (root, q, cb) -> cb.equal(root.get("id"), id);
        VoucherBatch batch = voucherBatchRepository.findOne(rlsSpec.and(byId))
                .orElseThrow(() -> new ApiException("Voucher batch not found: " + id, HttpStatus.NOT_FOUND));
        return toResponse(batch, null, redemptionCounts(List.of(batch)));
    }

    /** Ledger totals for ACTIVE batches in a company scope (null = all tenants, SYSADMIN only). */
    @Transactional(readOnly = true)
    /**
     * A platform admin with no tenant selected mints for the chosen router's company.
     * Company users arrive here already scoped, so this never widens their access; a
     * router of another company is still refused when the sessions are minted.
     */
    private String companyFromRouterIfUnscoped(String companyScope, Long deviceId) {
        if ((companyScope != null && !companyScope.isBlank()) || deviceId == null) {
            return companyScope;
        }
        return networkDeviceRepository.findById(deviceId)
                .filter(d -> Boolean.TRUE.equals(d.getActive()))
                .map(com.ikonex.ibs_api.networkdevice.entity.NetworkDevice::getCompanyId)
                .filter(c -> !c.isBlank())
                .orElse(companyScope);
    }

    public VoucherBatchSummaryResponse summarize(String companyScope) {
        Object[] row = normalizeRow(voucherBatchRepository.summarizeActive(companyScope));
        return VoucherBatchSummaryResponse.builder()
                .companyId(companyScope)
                .batches(toLong(row[0]))
                .vouchers(toLong(row[1]))
                .totalValue(money(row[2] instanceof BigDecimal b ? b
                        : row[2] instanceof Number n ? BigDecimal.valueOf(n.longValue()) : BigDecimal.ZERO))
                .build();
    }

    /** KES at scale 2 so the decimal-string contract always carries two decimals ("0.00", not "0"). */
    private static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private Object[] normalizeRow(Object[] row) {
        if (row != null && row.length == 1 && row[0] instanceof Object[] nested) {
            return nested;
        }
        return row == null || row.length < 3 ? new Object[] {0L, 0L, BigDecimal.ZERO} : row;
    }

    private List<String> codesOf(VoucherBatch batch) {
        if (batch.getSessionBatchId() == null) {
            return null;
        }
        return hotspotSessionRepository
                .findByVoucherBatchIdAndCompanyIdOrderByIdAsc(batch.getSessionBatchId(), batch.getCompanyId())
                .stream()
                .map(HotspotSession::getVoucherCode)
                .toList();
    }

    /** sessionBatchId → [minted rows, redeemed rows]. One grouped query per page. */
    private Map<String, long[]> redemptionCounts(List<VoucherBatch> batches) {
        List<String> ids = batches.stream().map(VoucherBatch::getSessionBatchId).filter(Objects::nonNull).distinct().toList();
        Map<String, long[]> counts = new HashMap<>();
        if (ids.isEmpty()) {
            return counts;
        }
        for (Object[] row : hotspotSessionRepository.countRedemptionsByVoucherBatchIds(ids)) {
            counts.put((String) row[0], new long[] {toLong(row[1]), toLong(row[2])});
        }
        return counts;
    }

    private String normalizeChannel(String channel) {
        if (channel == null || channel.isBlank()) {
            throw new ApiException("Voucher batch channel is required (CASH or BANK_TRANSFER)", HttpStatus.BAD_REQUEST);
        }
        String normalized = channel.trim().toUpperCase();
        if (!ALLOWED_CHANNELS.contains(normalized)) {
            throw new ApiException("Voucher batch channel must be CASH or BANK_TRANSFER", HttpStatus.BAD_REQUEST);
        }
        return normalized;
    }

    private int clampQuantity(Integer quantity) {
        if (quantity == null) {
            throw new ApiException("Voucher batch quantity is required", HttpStatus.BAD_REQUEST);
        }
        if (quantity > MAX_QUANTITY) {
            throw new ApiException("Voucher batch quantity must be at most " + MAX_QUANTITY, HttpStatus.BAD_REQUEST);
        }
        if (quantity < 1) {
            throw new ApiException("Voucher batch quantity must be at least 1", HttpStatus.BAD_REQUEST);
        }
        return quantity;
    }

    private int normalizeCodeLength(Integer codeLength) {
        if (codeLength == null) return 8;
        if (codeLength < 4 || codeLength > 12) return 8;
        return codeLength;
    }

    /** Display label VB-{company}-{yyyy}-{6 digits}; retried against the unique column. */
    String generateBatchNumber(String companyScope) {
        String year = BusinessTime.nowEat().format(YEAR_FORMAT);
        for (int attempt = 0; attempt < 10; attempt++) {
            int rnd = ThreadLocalRandom.current().nextInt(900000) + 100000;
            String candidate = "VB-" + companyScope + "-" + year + "-" + rnd;
            if (!voucherBatchRepository.existsByBatchNumber(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not allocate a unique voucher batch number");
    }

    private VoucherBatchResponse toResponse(VoucherBatch batch, List<String> codes, Map<String, long[]> counts) {
        long[] c = batch.getSessionBatchId() == null ? null : counts.get(batch.getSessionBatchId());
        return VoucherBatchResponse.builder()
                .batchId(batch.getId())
                .batchNumber(batch.getBatchNumber())
                .sessionBatchId(batch.getSessionBatchId())
                .companyId(batch.getCompanyId())
                .stationId(batch.getStationId())
                .packageId(batch.getPackageId())
                .packageName(batch.getPackageName())
                .quantity(batch.getQuantity())
                .unitPrice(money(batch.getUnitPrice()))
                .totalValue(money(batch.getTotalValue()))
                .channel(batch.getChannel())
                .status(batch.getStatus())
                .codePrefix(batch.getCodePrefix())
                .codeLength(batch.getCodeLength())
                .createdByUsername(batch.getCreatedByUsername())
                .createdAt(ApiTime.fromEat(batch.getCreatedAt()))
                .mintedCount(c != null ? c[0] : null)
                .redeemedCount(c != null ? c[1] : null)
                .codes(codes)
                .build();
    }

    private static long toLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }

    private Long parseLong(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            log.warn("[Voucher-Batch] Unparseable station id '{}'", value);
            return null;
        }
    }
}
