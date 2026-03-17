package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.exception.ApiException;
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

import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class TriggerPaymentService {

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final NetPackageRepository netPackageRepository;
    private final MpesaService mpesaService;

    // ── Trigger Payment + STK Push ────────────────────────────────────────────
    public TriggerPaymentResponse triggerPayment(TriggerPaymentRequest request) {

        // 1. Validate package exists
        NetPackage netPackage = netPackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException(
                        "Package not found with id: " + request.getPackageId(),
                        HttpStatus.NOT_FOUND));

        // 2. Validate package is active
        if (!Boolean.TRUE.equals(netPackage.getActiveStatus())) {
            throw new ApiException("Package is inactive", HttpStatus.BAD_REQUEST);
        }

        // 3. Get price from package — amount from net_packages.price
        String amount = netPackage.getPrice().toBigInteger().toString();

        // 4. Save payment record as pending
        TriggerPayment payment = TriggerPayment.builder()
                .packageId(request.getPackageId().intValue())
                .customerNumber(request.getCustomerNumber())
                .paymentmode("mpesa")
                .issuccessfull(false)
                .build();

        TriggerPayment saved = triggerPaymentRepository.save(payment);

        // 5. Trigger STK Push — sends prompt to customer phone
        try {
            StkPushResponseDto stkResponse = mpesaService.initiateStkPush(
                    request.getCustomerNumber(),
                    amount,
                    netPackage.getPackageName()
            );
            log.info("STK Push sent. CheckoutRequestID: {}", stkResponse.getCheckoutRequestID());
        } catch (Exception e) {
            log.error("STK Push failed: {}", e.getMessage());
        }

        return toResponse(saved, netPackage.getPackageName());
    }

    // ── Handle M-Pesa Callback ────────────────────────────────────────────────
    public void handleCallback(MpesaCallbackDto callbackDto) {

        var stkCallback = callbackDto.getBody().getStkCallback();
        int resultCode = stkCallback.getResultCode();
        boolean isSuccessful = resultCode == 0;

        log.info("M-Pesa Callback - ResultCode: {} Desc: {}",
                resultCode, stkCallback.getResultDesc());

        if (isSuccessful && stkCallback.getCallbackMetadata() != null) {
            stkCallback.getCallbackMetadata().getItem()
                    .forEach(item -> log.info("  {} = {}", item.getName(), item.getValue()));
        }

        // Update most recent pending payment
        // TODO: store CheckoutRequestID on payment record for exact matching
        triggerPaymentRepository.findAll().stream()
                .filter(p -> !Boolean.TRUE.equals(p.getIssuccessfull()))
                .findFirst()
                .ifPresent(p -> {
                    p.setIssuccessfull(isSuccessful);
                    triggerPaymentRepository.save(p);
                    log.info("Payment {} marked issuccessfull={}", p.getIdxno(), isSuccessful);
                });
    }

    // ── GET ALL with optional filters ─────────────────────────────────────────
    public List<TriggerPaymentResponse> getPayments(String paymentmode, Boolean issuccessfull) {
        return triggerPaymentRepository
                .findByFilters(paymentmode, issuccessfull)
                .stream()
                .map(payment -> {
                    String packageName = netPackageRepository
                            .findById(payment.getPackageId().longValue())
                            .map(NetPackage::getPackageName)
                            .orElse("Unknown Package");
                    return toResponse(payment, packageName);
                })
                .collect(Collectors.toList());
    }

    // ── Internal ──────────────────────────────────────────────────────────────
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
}