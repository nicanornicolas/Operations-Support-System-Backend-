package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.PppoePaymentRequest;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {
    private final PppoePaymentRepository pppoePaymentRepository;
    private final MpesaService mpesaService;
    private final SubscriptionService subscriptionService;

    public void initiateStkPush(PppoePaymentRequest request) {
        if (request.getCustomerId() == null) {
            throw new ApiException("Customer is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getAmount() == null || request.getAmount().signum() <= 0) {
            throw new ApiException("Payment amount must be greater than zero", HttpStatus.BAD_REQUEST);
        }
        subscriptionService.validatePppoeCustomer(request.getCustomerId());

        PppoePayment payment = PppoePayment.builder()
                .customerId(request.getCustomerId())
                .phoneNumber(request.getPhoneNumber())
                .amount(request.getAmount())
                .status(PppoePaymentStatus.PENDING)
                .isActive(true)
                .build();

        PppoePayment savedPayment = pppoePaymentRepository.save(payment);
        log.info("Saved PPPoE payment record: {}", savedPayment.getId());

        try {
            // Use existing MpesaService for real STK Push
            var stkResponse = mpesaService.initiateStkPush(
                    request.getPhoneNumber(),
                    request.getAmount().toBigInteger().toString(),
                    "PPPoE Package"
            );
            log.info("STK Push sent successfully for payment {}: CheckoutRequestID: {}", savedPayment.getId(), stkResponse.getCheckoutRequestID());
        } catch (Exception e) {
            log.error("Failed to initiate STK Push for payment {}: {}", savedPayment.getId(), e.getMessage(), e);
        }
    }

    @Transactional
    public void handleCallback(String mpesaReceipt) {
        if (mpesaReceipt == null || mpesaReceipt.trim().isEmpty()) {
            throw new ApiException("mpesaReceipt is required", HttpStatus.BAD_REQUEST);
        }

        PppoePayment payment = pppoePaymentRepository.findByMpesaReceipt(mpesaReceipt.trim())
                .orElseThrow(() -> new ApiException("Payment not found for receipt: " + mpesaReceipt, HttpStatus.NOT_FOUND));

        subscriptionService.validatePppoeCustomer(payment.getCustomerId());
        payment.setStatus(PppoePaymentStatus.COMPLETED);
        payment.setMpesaReceipt(mpesaReceipt.trim());
        pppoePaymentRepository.save(payment);

        subscriptionService.renewOrReactivateSubscription(payment.getCustomerId());
    }

    @Transactional
    public void activateSubscription(UUID customerId) {
        subscriptionService.renewOrReactivateSubscription(customerId);
    }
}
