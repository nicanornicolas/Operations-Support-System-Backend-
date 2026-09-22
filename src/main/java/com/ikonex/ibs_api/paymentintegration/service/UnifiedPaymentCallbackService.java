package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.repository.OrphanedMpesaCallbackRepository;
import com.ikonex.ibs_api.paymentintegration.entity.OrphanedMpesaCallback;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.util.Optional;
import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class UnifiedPaymentCallbackService {

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final OrphanedMpesaCallbackRepository orphanedCallbackRepository;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final HotspotSessionService hotspotSessionService;
    private final PaymentService paymentService;
    private final HotspotRadiusService hotspotRadiusService;
    private final NetPackageRepository netPackageRepository;
    private final AccountingService accountingService;
    private final CustomerUserRepository customerUserRepository;
    private final TvProvisioningService tvProvisioningService;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void processCallback(MpesaCallbackDto callbackDto) {
        if (callbackDto == null || callbackDto.getBody() == null || callbackDto.getBody().getStkCallback() == null) {
            throw new ApiException("Invalid M-Pesa callback payload", HttpStatus.BAD_REQUEST);
        }

        var stkCallback = callbackDto.getBody().getStkCallback();
        String checkoutRequestId = stkCallback.getCheckoutRequestID();

        if (checkoutRequestId == null || checkoutRequestId.isBlank()) {
            throw new ApiException("CheckoutRequestID is required", HttpStatus.BAD_REQUEST);
        }

        log.info("[CALLBACK_RECEIVED] CheckoutRequestID={}, ResultCode={}, ResultDesc={}",
                checkoutRequestId, stkCallback.getResultCode(), stkCallback.getResultDesc());

        // Try Hotspot payment first (check TriggerPayment table)
        Optional<TriggerPayment> hotspotPayment =
                triggerPaymentRepository.findByCheckoutRequestId(checkoutRequestId)
                        .or(() -> triggerPaymentRepository.findByTransactionReference(checkoutRequestId));
        if (hotspotPayment.isPresent()) {
            log.info("[CALLBACK] Routing to HOTSPOT payment handler");
            handleHotspotCallback(hotspotPayment.get(), callbackDto);
            return;
        }

        // Try PPPoE payment (check PppoePayment table)
        Optional<PppoePayment> pppoePayment =
                pppoePaymentRepository.findByCheckoutRequestId(checkoutRequestId);
        if (pppoePayment.isPresent()) {
            log.info("[CALLBACK] Routing to PPPoE payment handler");
            paymentService.handleCallback(callbackDto);
            return;
        }

        if (!orphanedCallbackRepository.existsByCheckoutRequestId(checkoutRequestId)) {
            orphanedCallbackRepository.save(OrphanedMpesaCallback.builder()
                    .checkoutRequestId(checkoutRequestId)
                    .resultCode(stkCallback.getResultCode())
                    .resultDesc(stkCallback.getResultDesc())
                    .receivedAt(LocalDateTime.now())
                    .build());
        }
        // Acknowledge M-Pesa after recording the evidence; retries cannot repair a missing local payment.
        log.error("[CALLBACK_ORPHANED] No payment found for CheckoutRequestID={}; recorded for investigation", checkoutRequestId);
    }

    private void handleHotspotCallback(TriggerPayment payment, MpesaCallbackDto callbackDto) {
        var stkCallback = callbackDto.getBody().getStkCallback();
        if (stkCallback.getResultCode() == null) {
            throw new ApiException("M-Pesa callback ResultCode is required", HttpStatus.BAD_REQUEST);
        }
        int resultCode = stkCallback.getResultCode();
        String resultDesc = stkCallback.getResultDesc();

        if (Boolean.TRUE.equals(payment.getIssuccessfull()) || "COMPLETED".equals(payment.getStatus())) {
            log.warn("[CALLBACK] Duplicate Hotspot callback ignored for CheckoutID: {}", payment.getCheckoutRequestId());
            return;
        }

        if (resultCode == 0) {
            String mpesaReceipt = null;
            try {
                if (stkCallback.getCallbackMetadata() != null) {
                    for (var item : stkCallback.getCallbackMetadata().getItem()) {
                        if ("MpesaReceiptNumber".equals(item.getName())) {
                            mpesaReceipt = String.valueOf(item.getValue());
                            break;
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("[CALLBACK] Could not extract M-Pesa receipt: {}", e.getMessage());
            }

            String phone = PhoneUtil.normalizePhone(payment.getCustomerNumber());
            // STK Query does not provide callback metadata; use the checkout ID as a traceable
            // reference when reconciliation replays a confirmed successful transaction.
            if (mpesaReceipt == null || mpesaReceipt.isBlank()) {
                mpesaReceipt = payment.getCheckoutRequestId();
            }
            // Persist the confirmed financial fact before touching the network
            // plane. A later RADIUS failure must retain both the receipt and
            // the reconciled amount for recovery.
            java.math.BigDecimal confirmedAmount = extractAmount(stkCallback);
            if (confirmedAmount != null && confirmedAmount.signum() > 0) {
                payment.setAmount(confirmedAmount);
            } else if (payment.getAmount() == null && payment.getPackageId() != null) {
                netPackageRepository.findById(payment.getPackageId().longValue())
                        .map(NetPackage::getPrice)
                        .filter(price -> price.signum() > 0)
                        .ifPresent(payment::setAmount);
            }
            payment.setMpesaReceipt(mpesaReceipt);
            payment.setIssuccessfull(true);
            triggerPaymentRepository.save(payment);
            postLedgerSettlement(payment, phone);
            boolean tvMacMissing = false;
            Optional<com.ikonex.ibs_api.networkdevice.entity.HotspotSession> activatedSession = Optional.empty();
            try {
                java.math.BigDecimal amount = extractAmount(stkCallback);
                activatedSession = hotspotSessionService.activateSessionByPaymentId(payment.getId(), mpesaReceipt, amount);
                if (activatedSession.isPresent()) {
                    payment.setVoucherCode(activatedSession.get().getVoucherCode());
                } else {
                    if (isTvPackage(payment.getPackageId())) {
                        // A TV sale MUST NOT silently degrade into a phone hotspot
                        // data session. Money is parked (COMPLETED is skipped below)
                        // so ops can capture the device MAC and provision the TV plane
                        // (MAB + entitlement) - never fall through to data provisioning.
                        tvMacMissing = true;
                        log.error("[TV] Payment {} settled but TV device MAC is missing; payment parked as PAID_TV_MAC_MISSING - manual MAC capture required",
                                payment.getId());
                    } else {
                        provisionWithoutPendingSession(payment, phone);
                    }
                }
            } catch (Exception e) {
                log.error("[CALLBACK] Hotspot RADIUS Provisioning Failed for CheckoutID: {}", payment.getCheckoutRequestId(), e);
                // Safaricom has confirmed the receipt. Provisioning is a
                // separate, recoverable concern and must not erase a payment.
                payment.setIssuccessfull(true);
                payment.setStatus("PAID_PROVISIONING_FAILED");
                payment.setMpesaReceipt(mpesaReceipt);
                triggerPaymentRepository.save(payment);
                // Do not throw here: throwing marks the surrounding transaction rollback-only and
                // loses the paid-but-unprovisioned status needed for safe operational recovery.
                return;
            }

            java.math.BigDecimal callbackAmount = extractAmount(stkCallback);
            if (callbackAmount != null && callbackAmount.signum() > 0) {
                payment.setAmount(callbackAmount);
            } else if (payment.getPackageId() != null) {
                // STK Query callbacks carry no CallbackMetadata, so extractAmount()
                // returns ZERO. Fall back to the package price (STK push price ==
                // package price at initiation) instead of silently skipping the GL post.
                netPackageRepository.findById(payment.getPackageId().longValue())
                        .filter(np -> np.getPrice() != null && np.getPrice().signum() > 0)
                        .ifPresent(np -> payment.setAmount(np.getPrice()));
            }
            if (payment.getAmount() != null && payment.getAmount().signum() <= 0) {
                payment.setAmount(null);
            }

            payment.setMpesaReceipt(mpesaReceipt);
            payment.setIssuccessfull(true);
            // TV payments whose device MAC was never captured stay parkable for ops
            // instead of being prematurely marked fully provisioned.
            payment.setStatus(tvMacMissing ? "PAID_TV_MAC_MISSING" : "COMPLETED");
            triggerPaymentRepository.save(payment);

            // TV plane: guest profile + MAB (VLAN30/IGMP) + ServiceEntitlement.
            // Best-effort — a provisioning failure here must not roll back the paid
            // receipt; the entitlement sweeper and force-post flows recover it.
            if (isTvPackage(payment.getPackageId())) {
                provisionTvPlane(payment, activatedSession, phone);
            }

            log.info("[CALLBACK] Hotspot Payment & RADIUS Provisioning COMPLETED successfully for Phone: {}, Receipt: {}", phone, mpesaReceipt);

        } else {
            payment.setIssuccessfull(false);
            payment.setStatus("FAILED: " + resultDesc);
            triggerPaymentRepository.save(payment);
            log.warn("[CALLBACK] Hotspot Payment Failed for CheckoutID: {}. Reason: {}", payment.getCheckoutRequestId(), resultDesc);
        }
    }

    private boolean isTvPackage(Integer packageId) {
        if (packageId == null) return false;
        try {
            return netPackageRepository.findById(packageId.longValue())
                    .map(np -> "TV".equalsIgnoreCase(np.getPackageCategory())
                            || "TV".equalsIgnoreCase(np.getServiceType()))
                    .orElse(false);
        } catch (Exception e) {
            return false;
        }
    }

    private void postLedgerSettlement(TriggerPayment payment, String phone) {
        if (payment.getAmount() == null) return;
        try {
            Long customerIdxno = phone == null || phone.isBlank() ? null
                    : customerUserRepository.findByPhoneNumber(phone).map(customer -> customer.getIdxno()).orElse(null);
            if (payment.getCompanyId() == null || payment.getCompanyId().isBlank()) {
                throw new ApiException("No company context for hotspot payment " + payment.getId(), HttpStatus.BAD_REQUEST);
            }
            boolean isTv = isTvPackage(payment.getPackageId());
            accountingService.postPaymentSettlement(payment.getId(), isTv ? "MPESA_TV" : "MPESA_HOTSPOT",
                    payment.getAmount(), FinancialDimensions.builder()
                            .companyId(payment.getCompanyId()).stationId(payment.getStationId())
                            .routerId(payment.getRouterId()).customerId(customerIdxno)
                            .serviceType(isTv ? "TV" : "HOTSPOT").transactionId(payment.getId()).build(),
                    isTv ? "4130" : "4100");
        } catch (Exception e) {
            // Do not overwrite PAID_PROVISIONING_FAILED later in this callback;
            // the receipt is preserved and finance can force-post it.
            log.error("[LEDGER] Failed to post payment {}: {}", payment.getId(), e.getMessage(), e);
        }
    }

    /**
     * TV plane: guest profile + MAB (VLAN30/IGMP) + ServiceEntitlement for the
     * live captive-portal purchase path (trigger_payments). Best-effort.
     */
    private void provisionTvPlane(TriggerPayment payment,
                                  Optional<com.ikonex.ibs_api.networkdevice.entity.HotspotSession> session,
                                  String phone) {
        if (session.isEmpty() || session.get().getMacAddress() == null || session.get().getMacAddress().isBlank()) {
            log.warn("[TV] Skipping TV plane provisioning: no device MAC for payment {}", payment.getId());
            return;
        }
        try {
            Long routerId = session.get().getDevice() != null ? session.get().getDevice().getId() : null;
            tvProvisioningService.provisionTvForPortal(
                    phone,
                    session.get().getMacAddress(),
                    payment.getPackageId().longValue(),
                    payment.getCompanyId(),
                    payment.getStationId(),
                    routerId,
                    session.get().getIpAddress(),
                    null);
            log.info("[TV] TV plane provisioned (MAB + entitlement) for payment {}", payment.getId());
        } catch (Exception e) {
            log.error("[TV] TV plane provisioning failed for payment {}: {}", payment.getId(), e.getMessage(), e);
        }
    }

    private java.math.BigDecimal extractAmount(MpesaCallbackDto.StkCallback stkCallback) {
        if (stkCallback.getCallbackMetadata() != null) {
            for (var item : stkCallback.getCallbackMetadata().getItem()) {
                if ("Amount".equals(item.getName()) && item.getValue() != null) {
                    return new java.math.BigDecimal(String.valueOf(item.getValue()));
                }
            }
        }
        return java.math.BigDecimal.ZERO;
    }

    private void provisionWithoutPendingSession(TriggerPayment payment, String phone) {
        NetPackage netPackage = netPackageRepository.findById(payment.getPackageId().longValue())
                .orElseThrow(() -> new IllegalStateException("Package not found for payment " + payment.getId()));
        int validity = netPackage.getValidityValue() == null ? 1 : netPackage.getValidityValue();
        int durationSeconds = "DAYS".equalsIgnoreCase(netPackage.getValidityType())
                ? validity * 86_400 : validity * 3_600;
        String rateLimit = netPackage.getRateLimit();
        if (rateLimit == null || rateLimit.isBlank()) {
            int down = netPackage.getSpeedDownload() == null ? 10 : netPackage.getSpeedDownload();
            int up = netPackage.getSpeedUpload() == null ? down : netPackage.getSpeedUpload();
            rateLimit = down + "M/" + up + "M";
        }
        String voucher = payment.getVoucherCode() == null ? phone : payment.getVoucherCode();
        hotspotRadiusService.provisionHotspotSubscriber(phone, null, voucher, durationSeconds, rateLimit);
        payment.setVoucherCode(voucher);
    }

    /** Idempotent, operator-invoked recovery for a confirmed payment whose
     * RADIUS write or immediate login failed. */
    @Transactional
    public void retryHotspotProvisioning(java.util.UUID paymentId) {
        TriggerPayment payment = triggerPaymentRepository.findById(paymentId)
                .orElseThrow(() -> new ApiException("Payment not found: " + paymentId, HttpStatus.NOT_FOUND));
        if (!Boolean.TRUE.equals(payment.getIssuccessfull())
                || !"PAID_PROVISIONING_FAILED".equals(payment.getStatus())) {
            throw new ApiException("Only paid provisioning failures can be retried", HttpStatus.CONFLICT);
        }
        var principal = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (principal != null && principal.getCompanyId() != null && !principal.getCompanyId().isBlank()
                && payment.getCompanyId() != null && !principal.getCompanyId().equals(payment.getCompanyId())) {
            throw new ApiException("Payment does not belong to the current company", HttpStatus.FORBIDDEN);
        }
        var session = hotspotSessionService.retryProvisioning(paymentId);
        payment.setVoucherCode(session.getVoucherCode());
        payment.setStatus("COMPLETED");
        triggerPaymentRepository.save(payment);
    }
}
