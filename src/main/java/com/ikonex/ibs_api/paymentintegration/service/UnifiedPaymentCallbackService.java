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
import com.ikonex.ibs_api.paymentintegration.event.HotspotPaymentSettledEvent;
import com.ikonex.ibs_api.paymentintegration.event.TvPaymentSettledEvent;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.repository.OrphanedMpesaCallbackRepository;
import com.ikonex.ibs_api.paymentintegration.entity.OrphanedMpesaCallback;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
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
    private final ApplicationEventPublisher eventPublisher;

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
            // Keep the payer, amount and receipt so TvOrphanCallbackMatcher can link a
            // TV payment whose STK outcome was unknown (no checkout id stored).
            java.math.BigDecimal orphanAmount = extractAmount(stkCallback);
            orphanedCallbackRepository.save(OrphanedMpesaCallback.builder()
                    .checkoutRequestId(checkoutRequestId)
                    .resultCode(stkCallback.getResultCode())
                    .resultDesc(stkCallback.getResultDesc())
                    .receivedAt(com.ikonex.ibs_api.common.util.BusinessTime.nowEat())
                    .payerPhone(PhoneUtil.normalizeLenient(metadataValue(stkCallback, "PhoneNumber")))
                    .amount(orphanAmount != null && orphanAmount.signum() > 0 ? orphanAmount.setScale(2, java.math.RoundingMode.HALF_UP) : null)
                    .mpesaReceipt(metadataValue(stkCallback, "MpesaReceiptNumber"))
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

        // Any settled status (PAID_GL_POSTED, PAID_GL_PENDING, PAID_PROVISIONING_FAILED,
        // COMPLETED, ...) means the money already landed: a replayed callback (Daraja
        // retry or STK-query reconciliation) must not re-post the ledger or re-provision.
        // Unprovisioned payments are retried by the provisioning sweep instead.
        if (Boolean.TRUE.equals(payment.getIssuccessfull())) {
            log.warn("[CALLBACK] Duplicate Hotspot callback ignored for CheckoutID: {} (status {})",
                    payment.getCheckoutRequestId(), payment.getStatus());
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
            // TV purchases are provisioned from the MAC stored on the payment (the
            // captive-portal TV flow has no hotspot session), after this settlement
            // commits (TvPaymentSettledEvent). Only a payment with no MAC at all is
            // parked for manual capture.
            boolean isTv = isTvPackage(payment.getPackageId());
            boolean tvMacMissing = isTv && (payment.getMacAddress() == null || payment.getMacAddress().isBlank());
            if (tvMacMissing) {
                log.error("[TV] Payment {} settled but has no TV device MAC; parked as PAID_TV_MAC_MISSING - manual MAC capture required",
                        payment.getId());
            }
            if (payment.getSessionId() == null && !isTv) {
                provisionWithoutPendingSession(payment, phone);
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
            if (payment.getSettledAt() == null) {
                payment.setSettledAt(com.ikonex.ibs_api.common.util.BusinessTime.nowEat());
            }
            payment.setStatus(tvMacMissing ? "PAID_TV_MAC_MISSING" : "PAID_GL_POSTED");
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

                    // TV packages post to Cr 4130 (TV Service Revenue) with a TV
                    // service_type dimension; everything else stays Hotspot/4100.
                    String serviceTypeDim = isTv ? "TV" : "HOTSPOT";
                    String revenueAccount = isTv ? "4130" : "4100";

                    FinancialDimensions dimensions = FinancialDimensions.builder()
                            .companyId(payment.getCompanyId())
                            .stationId(payment.getStationId())
                            .routerId(payment.getRouterId())
                            .customerId(customerIdxno)
                            .serviceType(serviceTypeDim)
                            .transactionId(payment.getId())
                            .build();

                    accountingService.postPaymentSettlement(
                            payment.getId(),
                            isTv ? "MPESA_TV" : "MPESA_HOTSPOT",
                            payment.getAmount(),
                            dimensions,
                            revenueAccount
                    );
                    log.info("[LEDGER] Posted {} payment {} to ledger (account {})",
                            serviceTypeDim, payment.getId(), revenueAccount);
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

            // TV plane: guest profile + MAB (VLAN30/IGMP) + ServiceEntitlement, after
            // commit and in its own transaction (TvPaymentProvisioningService). A
            // failure parks the payment PAID_PROVISIONING_FAILED for the retry sweep;
            // it can never roll back this settled receipt.
            if (isTv) {
                eventPublisher.publishEvent(new TvPaymentSettledEvent(payment.getId()));
            }
            eventPublisher.publishEvent(new com.ikonex.ibs_api.paymentintegration.event.PaymentConfirmedEvent(
                    phone, payment.getCompanyId(), payment.getAmount(), mpesaReceipt, isTv ? "TV" : "HOTSPOT", null));

            // Internet access follows the money, not the GL write: a PAID_GL_PENDING
            // payment is still paid and must be connected; the GL is force-posted later.
            if (!tvMacMissing && payment.getSessionId() != null
                    && ("PAID_GL_POSTED".equals(payment.getStatus()) || "PAID_GL_PENDING".equals(payment.getStatus()))) {
                eventPublisher.publishEvent(new HotspotPaymentSettledEvent(payment.getId()));
            }

            log.info("[CALLBACK] Hotspot payment settlement recorded for Phone: {}, Receipt: {}", phone, mpesaReceipt);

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

    private static String metadataValue(MpesaCallbackDto.StkCallback stkCallback, String name) {
        if (stkCallback.getCallbackMetadata() == null || stkCallback.getCallbackMetadata().getItem() == null) {
            return null;
        }
        for (var item : stkCallback.getCallbackMetadata().getItem()) {
            if (name.equals(item.getName()) && item.getValue() != null) {
                Object v = item.getValue();
                // Daraja sends PhoneNumber as a JSON number; avoid "2.547E11".
                if (v instanceof Number n) {
                    return new java.math.BigDecimal(n.toString()).toPlainString();
                }
                return String.valueOf(v);
            }
        }
        return null;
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
