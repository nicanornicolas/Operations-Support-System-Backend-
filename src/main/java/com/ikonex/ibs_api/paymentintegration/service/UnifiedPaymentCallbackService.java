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
                triggerPaymentRepository.findByCheckoutRequestId(checkoutRequestId);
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
            try {
                java.math.BigDecimal amount = extractAmount(stkCallback);
                Optional<com.ikonex.ibs_api.networkdevice.entity.HotspotSession> session =
                        hotspotSessionService.activateSession(phone, mpesaReceipt, amount, payment.getId());
                if (session.isPresent()) {
                    payment.setVoucherCode(session.get().getVoucherCode());
                } else {
                    provisionWithoutPendingSession(payment, phone);
                }
            } catch (Exception e) {
                log.error("[CALLBACK] Hotspot RADIUS Provisioning Failed for CheckoutID: {}", payment.getCheckoutRequestId(), e);
                payment.setIssuccessfull(false);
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
            payment.setStatus("COMPLETED");
            triggerPaymentRepository.save(payment);

            // Post to dimensional ledger
            if (payment.getAmount() != null) {
                try {
                    Long customerIdxno = null;
                    if (phone != null && !phone.isBlank()) {
                        var customerOpt = customerUserRepository.findByPhoneNumber(phone);
                        if (customerOpt.isPresent()) {
                            customerIdxno = customerOpt.get().getIdxno();
                        }
                    }

                    // R-03: no default-company fallback — trigger_payments is
                    // stamped with company_id at initiation (R-04); legacy rows
                    // without one fail closed instead of posting NULL-company GL.
                    if (payment.getCompanyId() == null || payment.getCompanyId().isBlank()) {
                        throw new ApiException("No company context for hotspot payment " + payment.getId(),
                                HttpStatus.BAD_REQUEST);
                    }
                    FinancialDimensions dimensions = FinancialDimensions.builder()
                            .companyId(payment.getCompanyId())
                            .stationId(payment.getStationId())
                            .routerId(payment.getRouterId())
                            .customerId(customerIdxno)
                            .serviceType("HOTSPOT")
                            .transactionId(payment.getId())
                            .build();

                    accountingService.postPaymentSettlement(
                            payment.getId(),
                            "MPESA_HOTSPOT",
                            payment.getAmount(),
                            dimensions,
                            "4100"
                    );
                    log.info("[LEDGER] Posted Hotspot payment {} to ledger", payment.getId());
                } catch (Exception e) {
                    log.error("[LEDGER] Failed to post Hotspot payment {} to ledger: {}",
                               payment.getId(), e.getMessage(), e);
                    // Keep the receipt visible and force-postable: the STK push DID
                    // settle, only the GL write failed.
                    payment.setStatus("PAID_GL_PENDING");
                    try {
                        triggerPaymentRepository.save(payment);
                    } catch (Exception saveEx) {
                        log.error("[LEDGER] Failed to mark payment {} PAID_GL_PENDING",
                                payment.getId(), saveEx);
                    }
                }
            }

            log.info("[CALLBACK] Hotspot Payment & RADIUS Provisioning COMPLETED successfully for Phone: {}, Receipt: {}", phone, mpesaReceipt);

        } else {
            payment.setIssuccessfull(false);
            payment.setStatus("FAILED: " + resultDesc);
            triggerPaymentRepository.save(payment);
            log.warn("[CALLBACK] Hotspot Payment Failed for CheckoutID: {}. Reason: {}", payment.getCheckoutRequestId(), resultDesc);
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
}
