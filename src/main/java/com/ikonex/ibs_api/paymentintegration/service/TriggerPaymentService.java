package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentRequest;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentResponse;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class TriggerPaymentService {

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final NetPackageRepository netPackageRepository;
    private final MpesaService mpesaService;
    private final HotspotSessionService hotspotSessionService;

    @Transactional(noRollbackFor = ApiException.class)
    public TriggerPaymentResponse triggerPayment(TriggerPaymentRequest request) {
        NetPackage netPackage = netPackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException("Package not found with id: " + request.getPackageId(), HttpStatus.NOT_FOUND));
        if (!Boolean.TRUE.equals(netPackage.getActiveStatus())) {
             throw new ApiException("Package is inactive", HttpStatus.BAD_REQUEST);
        }
        String amount = netPackage.getPrice().toBigInteger().toString();
        TriggerPayment payment = TriggerPayment.builder()
                .packageId(request.getPackageId().intValue())
                .customerNumber(request.getCustomerNumber())
                .paymentmode("mpesa")
                .issuccessfull(false)
                .status("INITIATING")
                .build();
        TriggerPayment saved = triggerPaymentRepository.save(payment);
        
        try {
            String accountRef = "IBS_HOTSPOT_" + request.getPackageId();
            String transactionDesc = "Hotspot Internet Access";
            StkPushResponseDto stkResponse = mpesaService.initiateStkPush(
                    request.getCustomerNumber(), amount, accountRef, transactionDesc);
            if (stkResponse != null && "0".equals(stkResponse.getResponseCode())
                    && stkResponse.getCheckoutRequestID() != null && !stkResponse.getCheckoutRequestID().isBlank()) {
                saved.setCheckoutRequestId(stkResponse.getCheckoutRequestID());
                saved.setStatus("PENDING_USER_PIN");
                saved = triggerPaymentRepository.save(saved);
                log.info("Saved CheckoutRequestID {} for payment ID {}", stkResponse.getCheckoutRequestID(), saved.getIdxno());
            } else {
                saved.setStatus("INITIATION_FAILED");
                triggerPaymentRepository.save(saved);
                String reason = stkResponse == null ? "empty response" : stkResponse.getResponseDescription();
                throw new ApiException("M-Pesa did not accept the STK push: " + reason, HttpStatus.BAD_GATEWAY);
            }
        } catch (Exception e) {
            if (!(e instanceof ApiException)) {
                saved.setStatus("INITIATION_FAILED");
                triggerPaymentRepository.save(saved);
            }
            log.error("STK Push failed for payment {}: {}", saved.getIdxno(), e.getMessage(), e);
            if (e instanceof ApiException apiException) {
                throw apiException;
            }
            throw new ApiException("Unable to initiate M-Pesa STK push", HttpStatus.BAD_GATEWAY);
        }
        return toResponse(saved, netPackage.getPackageName());
    }

    public void handleCallback(MpesaCallbackDto callbackDto) {
        if (callbackDto == null || callbackDto.getBody() == null || callbackDto.getBody().getStkCallback() == null) {
            throw new ApiException("Invalid M-Pesa callback payload", HttpStatus.BAD_REQUEST);
        }
        var stkCallback = callbackDto.getBody().getStkCallback();
        if (stkCallback.getResultCode() == null) {
            throw new ApiException("M-Pesa callback ResultCode is required", HttpStatus.BAD_REQUEST);
        }
        int resultCode = stkCallback.getResultCode();
        boolean isSuccessful = resultCode == 0;
        log.info("M-Pesa Callback - ResultCode: {} Desc: {}", resultCode, stkCallback.getResultDesc());

        String mpesaRefTemp = null;
        String phoneTemp = null;
        BigDecimal amountTemp = BigDecimal.ZERO;

        if (isSuccessful && stkCallback.getCallbackMetadata() != null) {
            for (var item : stkCallback.getCallbackMetadata().getItem()) {
                log.info("  {} = {}", item.getName(), item.getValue());
                switch (item.getName()) {
                    case "MpesaReceiptNumber" -> mpesaRefTemp = String.valueOf(item.getValue());
                    case "PhoneNumber"        -> phoneTemp    = PhoneUtil.normalizePhone(String.valueOf(item.getValue()));
                    case "Amount"             -> amountTemp   = new BigDecimal(String.valueOf(item.getValue()));
                }
            }
        }

        final String finalMpesaRef = mpesaRefTemp;
        final String finalPhone = phoneTemp;
        final BigDecimal finalAmount = amountTemp;

        // Use findByCheckoutRequestId instead of findAll().stream().filter() (performance fix)
        triggerPaymentRepository.findByCheckoutRequestId(stkCallback.getCheckoutRequestID())
                .ifPresent(p -> {
                    p.setIssuccessfull(isSuccessful);
                    triggerPaymentRepository.save(p);
                    log.info("Payment {} marked issuccessfull={}", p.getIdxno(), isSuccessful);
               
                    if (isSuccessful && finalPhone != null) {
                        try {
                            hotspotSessionService.activateSession(finalPhone, finalMpesaRef, finalAmount).ifPresent(session -> {
                                p.setVoucherCode(session.getVoucherCode());
                                session.setPaymentId(p.getIdxno());
                                triggerPaymentRepository.save(p);
                                log.info("Hotspot session activated — voucher: {}, phone: {}, ref: {}",
                                        session.getVoucherCode(), finalPhone, finalMpesaRef);
                            });
                        } catch (Exception e) {
                            log.error("Failed to activate hotspot session: {}", e.getMessage(), e);
                        }
                    }
                });
    }

    public List<TriggerPaymentResponse> getPayments(String paymentmode, Boolean issuccessfull) {
        return triggerPaymentRepository.findByFilters(paymentmode, issuccessfull).stream()
                .map(payment -> {
                    String packageName = netPackageRepository.findById(payment.getPackageId().longValue())
                            .map(NetPackage::getPackageName).orElse("Unknown Package");
                    return toResponse(payment, packageName);
                }).collect(Collectors.toList());
    }

    private TriggerPaymentResponse toResponse(TriggerPayment payment, String packageName) {
        return TriggerPaymentResponse.builder()
                .idxno(payment.getIdxno())
                .packageId(payment.getPackageId().longValue())
                .packageName(packageName)
                .customerNumber(payment.getCustomerNumber())
                .paymentmode(payment.getPaymentmode())
                .issuccessfull(payment.getIssuccessfull())
                .datecreated(payment.getDatecreated())
                .voucherCode(payment.getVoucherCode())
                .checkoutRequestId(payment.getCheckoutRequestId())
                .status(payment.getStatus())
                .build();
    }
}
