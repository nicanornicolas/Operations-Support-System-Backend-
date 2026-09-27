package com.ikonex.ibs_api.finance.voucher.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.finance.voucher.dto.GenerateVoucherBatchRequest;
import com.ikonex.ibs_api.finance.voucher.dto.VoucherBatchResponse;
import com.ikonex.ibs_api.finance.voucher.entity.VoucherBatch;
import com.ikonex.ibs_api.finance.voucher.repository.VoucherBatchRepository;
import com.ikonex.ibs_api.networkdevice.dto.ManualVoucherRequest;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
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
import java.util.List;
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

    private final VoucherBatchRepository voucherBatchRepository;
    private final NetPackageRepository netPackageRepository;
    private final HotspotSessionService hotspotSessionService;
    private final AccountingService accountingService;

    @Transactional
    public VoucherBatchResponse generateBatch(GenerateVoucherBatchRequest request, String operatorUsername, String companyScope) {
        String channel = normalizeChannel(request.getChannel());
        int quantity = clampQuantity(request.getQuantity());
        int codeLength = normalizeCodeLength(request.getCodeLength());

        NetPackage pkg = netPackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException("Package not found: " + request.getPackageId(), HttpStatus.NOT_FOUND));
        if (!Boolean.TRUE.equals(pkg.getActiveStatus())) {
            throw new ApiException("Package is inactive", HttpStatus.BAD_REQUEST);
        }

        List<String> codes = hotspotSessionService.generateVoucherCodes(quantity, request.getCodePrefix(), codeLength);

        ManualVoucherRequest mintRequest = new ManualVoucherRequest();
        mintRequest.setPackageId(pkg.getIdxno());
        mintRequest.setCount(quantity);
        mintRequest.setStationId(request.getStationId());
        mintRequest.setCompanyId(companyScope);
        mintRequest.setDeviceId(request.getDeviceId());
        mintRequest.setVoucherType("PAID");
        List<HotspotSession> sessions = hotspotSessionService.createManualVouchers(mintRequest, codes);
        // A platform admin minting without a company scope sells on behalf of the router's company.
        String effectiveCompany = companyScope != null && !companyScope.isBlank() ? companyScope
                : sessions.isEmpty() ? null : sessions.get(0).getCompanyId();

        boolean hasPrice = pkg.getPrice() != null && pkg.getPrice().signum() > 0;
        BigDecimal unitPrice = hasPrice ? pkg.getPrice() : BigDecimal.ZERO;
        BigDecimal totalValue = hasPrice ? unitPrice.multiply(BigDecimal.valueOf(quantity)) : BigDecimal.ZERO;

        VoucherBatch batch = VoucherBatch.builder()
                .batchNumber(generateBatchNumber(effectiveCompany))
                .companyId(effectiveCompany)
                .packageId(pkg.getIdxno())
                .packageName(pkg.getPackageName())
                .quantity(quantity)
                .unitPrice(unitPrice)
                .totalValue(totalValue)
                .codePrefix(request.getCodePrefix() != null ? request.getCodePrefix().trim().toUpperCase() : null)
                .codeLength(codeLength)
                .channel(channel)
                .status("ACTIVE")
                .createdByUsername(operatorUsername)
                .build();
        VoucherBatch saved = voucherBatchRepository.save(batch);

        if (hasPrice && !sessions.isEmpty()) {
            Long routerId = sessions.get(0).getDevice() != null ? sessions.get(0).getDevice().getId() : null;
            Long stationId = parseLong(sessions.get(0).getStationId());
            FinancialDimensions dimensions = FinancialDimensions.builder()
                    .companyId(effectiveCompany)
                    .stationId(stationId)
                    .routerId(routerId)
                    .serviceType("HOTSPOT")
                    .packageId(pkg.getIdxno())
                    .transactionId(saved.getId())
                    .build();
            accountingService.postManualPayment(
                    saved.getId(),
                    "MANUAL_VOUCHER",
                    totalValue,
                    dimensions,
                    channel.equals("BANK_TRANSFER") ? "1120" : "1130",
                    "4100");
            log.info("[VOUCHER-BATCH] Posted GL for batch {} — Dr {} / Cr 4100, value {}",
                    saved.getBatchNumber(), channel.equals("BANK_TRANSFER") ? "1120" : "1130", totalValue);
        } else {
            log.info("[VOUCHER-BATCH] No GL posted for batch {} — package {} has no price (or no sessions minted)",
                    saved.getBatchNumber(), pkg.getPackageName());
        }

        return toResponse(saved, codes);
    }

    @Transactional(readOnly = true)
    public Page<VoucherBatchResponse> pageBatches(Specification<VoucherBatch> rlsSpec, Pageable pageable) {
        return voucherBatchRepository.findAll(rlsSpec, pageable).map(b -> toResponse(b, null));
    }

    @Transactional(readOnly = true)
    public VoucherBatchResponse getBatch(UUID id) {
        VoucherBatch batch = voucherBatchRepository.findById(id)
                .orElseThrow(() -> new ApiException("Voucher batch not found: " + id, HttpStatus.NOT_FOUND));
        return toResponse(batch, null);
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

    private String generateBatchNumber(String companyScope) {
        String year = BusinessTime.nowEat().format(YEAR_FORMAT);
        int rnd = ThreadLocalRandom.current().nextInt(900000) + 100000;
        return "VB-" + companyScope + "-" + year + "-" + rnd;
    }

    private VoucherBatchResponse toResponse(VoucherBatch batch, List<String> codes) {
        return VoucherBatchResponse.builder()
                .batchId(batch.getId())
                .batchNumber(batch.getBatchNumber())
                .packageName(batch.getPackageName())
                .quantity(batch.getQuantity())
                .unitPrice(batch.getUnitPrice())
                .totalValue(batch.getTotalValue())
                .channel(batch.getChannel())
                .status(batch.getStatus())
                .codePrefix(batch.getCodePrefix())
                .codeLength(batch.getCodeLength())
                .createdByUsername(batch.getCreatedByUsername())
                .createdAt(batch.getCreatedAt())
                .codes(codes)
                .build();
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