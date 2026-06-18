package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.PppoePaymentRequest;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {
    private final PppoePaymentRepository pppoePaymentRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final MpesaService mpesaService;

    public void initiateStkPush(PppoePaymentRequest request) {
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
        PppoePayment payment = pppoePaymentRepository.findByMpesaReceipt(mpesaReceipt).orElse(null);
        if (payment != null) {
            payment.setStatus(PppoePaymentStatus.COMPLETED);
            payment.setMpesaReceipt(mpesaReceipt);
            pppoePaymentRepository.save(payment);

            // Renew or activate subscription on successful payment
            renewOrActivateSubscription(payment.getCustomerId());
        }
    }

    private void renewOrActivateSubscription(UUID customerId) {
        var subscriptionOpt = pppoeSubscriptionRepository.findByCustomerId(customerId).stream()
                .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                .findFirst();

        if (subscriptionOpt.isPresent()) {
            PppoeSubscription subscription = subscriptionOpt.get();
            PppoePackage pppoePackage = pppoePackageRepository.findById(subscription.getPackageId())
                    .orElseThrow(() -> new RuntimeException("Package not found"));

            LocalDate newStartDate = LocalDate.now();
            LocalDate newExpiryDate = newStartDate.plusDays(pppoePackage.getDurationDays());

            subscription.setStartDate(newStartDate);
            subscription.setExpiryDate(newExpiryDate);
            subscription.setStatus(PppoeSubscriptionStatus.ACTIVE);
            subscription.setIsActive(true);
            pppoeSubscriptionRepository.save(subscription);
        }
    }

    @Transactional
    public void activateSubscription(UUID customerId) {
    }
}
