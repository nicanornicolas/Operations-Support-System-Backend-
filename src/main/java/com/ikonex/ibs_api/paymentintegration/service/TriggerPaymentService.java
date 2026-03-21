package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.exception.ApiException;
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
    private final HotspotSessionService hotspotSessionService; // only new injection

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
                .build();
        TriggerPayment saved = triggerPaymentRepository.save(payment);
        try {
            StkPushResponseDto stkResponse = mpesaService.initiateStkPush(
                    request.getCustomerNumber(), amount, netPackage.getPackageName());
            log.info("STK Push sent. CheckoutRequestID: {}", stkResponse.getCheckoutRequestID());
        } catch (Exception e) {
            log.error("STK Push failed: {}", e.getMessage());
        }
        return toResponse(saved, netPackage.getPackageName());
    }

    public void handleCallback(MpesaCallbackDto callbackDto) {
        var stkCallback = callbackDto.getBody().getStkCallback();
        int resultCode = stkCallback.getResultCode();
        boolean isSuccessful = resultCode == 0;
        log.info("M-Pesa Callback - ResultCode: {} Desc: {}", resultCode, stkCallback.getResultDesc());

        String mpesaRef = null;
        String phone = null;
        BigDecimal amount = BigDecimal.ZERO;

        if (isSuccessful && stkCallback.getCallbackMetadata() != null) {
            for (var item : stkCallback.getCallbackMetadata().getItem()) {
                log.info("  {} = {}", item.getName(), item.getValue());
                switch (item.getName()) {
                    case "MpesaReceiptNumber" -> mpesaRef = String.valueOf(item.getValue());
                    case "PhoneNumber"        -> phone    = normalizePhone(String.valueOf(item.getValue()));
                    case "Amount"             -> amount   = new BigDecimal(String.valueOf(item.getValue()));
                }
            }
        }

        // Update existing payment record — unchanged from your original
        triggerPaymentRepository.findAll().stream()
                .filter(p -> !Boolean.TRUE.equals(p.getIssuccessfull()))
                .findFirst()
                .ifPresent(p -> {
                    p.setIssuccessfull(isSuccessful);
                    triggerPaymentRepository.save(p);
                    log.info("Payment {} marked issuccessfull={}", p.getIdxno(), isSuccessful);
                });

        // Activate hotspot session — new addition
        if (isSuccessful && phone != null && mpesaRef != null) {
            try {
                hotspotSessionService.activateSession(phone, mpesaRef, amount);
                log.info("Hotspot session activated for phone: {}, ref: {}", phone, mpesaRef);
            } catch (Exception e) {
                log.warn("Hotspot activation failed for phone {}: {}", phone, e.getMessage());
            }
        }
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
                .build();
    }

    private String normalizePhone(String phone) {
        if (phone == null) return null;
        if (phone.startsWith("254"))  return "0" + phone.substring(3);
        if (phone.startsWith("+254")) return "0" + phone.substring(4);
        return phone;
    }
}