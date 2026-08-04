package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.PppoePaymentRequest;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;

import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {
    private final PppoePaymentRepository pppoePaymentRepository;
    private final MpesaService mpesaService;
    private final SubscriptionService subscriptionService;
    private final CustomerUserRepository customerUserRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final AccountingService accountingService;

    @Transactional
    public void initiateStkPush(PppoePaymentRequest request) {
        if (request.getCustomerId() == null) {
            throw new ApiException("Customer is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getAmount() == null || request.getAmount().signum() <= 0) {
            throw new ApiException("Payment amount must be greater than zero", HttpStatus.BAD_REQUEST);
        }
        subscriptionService.validatePppoeCustomer(request.getCustomerId());

        CustomerUser customer = customerUserRepository.findByUserid(request.getCustomerId().toString())
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
        Long customerIdxno = customer.getIdxno();

        PppoeAccount account = null;
        if (request.getAccountId() != null) {
            account = pppoeAccountRepository.findById(request.getAccountId())
                    .orElseThrow(() -> new ApiException("PPPoE account not found", HttpStatus.NOT_FOUND));
            if (!account.getCustomerId().equals(request.getCustomerId())) {
                throw new ApiException("PPPoE account does not belong to customer", HttpStatus.BAD_REQUEST);
            }
        } else {
            List<PppoeAccount> accounts = pppoeAccountRepository.findByCustomerId(request.getCustomerId());
            if (!accounts.isEmpty()) {
                account = accounts.get(0);
            }
        }

        PppoeSubscription subscription = null;
        if (request.getSubscriptionId() != null) {
            subscription = pppoeSubscriptionRepository.findById(request.getSubscriptionId())
                    .orElseThrow(() -> new ApiException("PPPoE subscription not found", HttpStatus.NOT_FOUND));
            if (!subscription.getCustomerId().equals(request.getCustomerId())) {
                throw new ApiException("PPPoE subscription does not belong to customer", HttpStatus.BAD_REQUEST);
            }
            if (account != null && subscription.getAccount() != null && !subscription.getAccount().getId().equals(account.getId())) {
                throw new ApiException("PPPoE subscription does not belong to account", HttpStatus.BAD_REQUEST);
            }
        } else {
            List<PppoeSubscription> activeSubs = account != null
                    ? pppoeSubscriptionRepository.findByAccount_IdAndStatus(account.getId(), PppoeSubscriptionStatus.ACTIVE)
                    : pppoeSubscriptionRepository.findByCustomerIdAndStatus(request.getCustomerId(), PppoeSubscriptionStatus.ACTIVE);
            if (!activeSubs.isEmpty()) {
                subscription = activeSubs.stream()
                        .max((s1, s2) -> s1.getCreatedAt().compareTo(s2.getCreatedAt()))
                        .orElse(null);
            }
        }

        PppoePayment payment = PppoePayment.builder()
                .customerId(request.getCustomerId())
                .customerIdxno(customerIdxno)
                .account(account)
                .subscription(subscription)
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
            if (stkResponse == null || stkResponse.getCheckoutRequestID() == null || stkResponse.getCheckoutRequestID().isBlank()) {
                throw new ApiException("M-Pesa did not return a CheckoutRequestID", HttpStatus.BAD_GATEWAY);
            }
            savedPayment.setCheckoutRequestId(stkResponse.getCheckoutRequestID());
            pppoePaymentRepository.save(savedPayment);
            log.info("STK Push sent successfully for payment {}: CheckoutRequestID: {}", savedPayment.getId(), stkResponse.getCheckoutRequestID());
        } catch (Exception e) {
            log.error("Failed to initiate STK Push for payment {}: {}", savedPayment.getId(), e.getMessage(), e);
            savedPayment.setStatus(PppoePaymentStatus.FAILED);
            pppoePaymentRepository.save(savedPayment);
        }
    }

    @Transactional
    public void handleCallback(MpesaCallbackDto callbackDto) {
        MpesaCallbackDto.StkCallback stkCallback = extractStkCallback(callbackDto);
        String checkoutRequestId = requireText(stkCallback.getCheckoutRequestID(), "CheckoutRequestID is required");

        PppoePayment payment = pppoePaymentRepository.findByCheckoutRequestId(checkoutRequestId)
                .orElseThrow(() -> new ApiException("Payment not found for checkout request: " + checkoutRequestId, HttpStatus.NOT_FOUND));

        if (stkCallback.getResultCode() == null) {
            throw new ApiException("M-Pesa callback ResultCode is required", HttpStatus.BAD_REQUEST);
        }

        if (stkCallback.getResultCode() != 0) {
            payment.setStatus(PppoePaymentStatus.FAILED);
            pppoePaymentRepository.save(payment);
            log.warn("PPPoE M-Pesa payment {} failed: {}", payment.getId(), stkCallback.getResultDesc());
            return;
        }

        String mpesaReceipt = extractMetadataValue(stkCallback, "MpesaReceiptNumber");
        completePayment(payment, mpesaReceipt);
    }

    @Transactional
    public void handleCallback(String mpesaReceipt) {
        String trimmedReceipt = requireText(mpesaReceipt, "mpesaReceipt is required");
        PppoePayment payment = pppoePaymentRepository.findByMpesaReceipt(trimmedReceipt)
                .orElseThrow(() -> new ApiException("Payment not found for receipt: " + mpesaReceipt, HttpStatus.NOT_FOUND));

        completePayment(payment, trimmedReceipt);
    }

    private void completePayment(PppoePayment payment, String mpesaReceipt) {
        String trimmedReceipt = requireText(mpesaReceipt, "MpesaReceiptNumber is required");

        subscriptionService.validatePppoeCustomer(payment.getCustomerId());
        payment.setStatus(PppoePaymentStatus.COMPLETED);
        payment.setMpesaReceipt(trimmedReceipt);
        payment = pppoePaymentRepository.saveAndFlush(payment);
        accountingService.postMpesaReceipt(payment);

        UUID accountId = payment.getAccount() != null ? payment.getAccount().getId() : null;
        UUID subscriptionId = payment.getSubscription() != null ? payment.getSubscription().getId() : null;
        subscriptionService.renewOrReactivateSubscriptionForPayment(payment.getCustomerId(), accountId, subscriptionId);
    }

    private MpesaCallbackDto.StkCallback extractStkCallback(MpesaCallbackDto callbackDto) {
        if (callbackDto == null || callbackDto.getBody() == null || callbackDto.getBody().getStkCallback() == null) {
            throw new ApiException("Invalid M-Pesa callback payload", HttpStatus.BAD_REQUEST);
        }
        return callbackDto.getBody().getStkCallback();
    }

    private String extractMetadataValue(MpesaCallbackDto.StkCallback stkCallback, String name) {
        if (stkCallback.getCallbackMetadata() == null || stkCallback.getCallbackMetadata().getItem() == null) {
            return null;
        }
        return stkCallback.getCallbackMetadata().getItem().stream()
                .filter(item -> name.equals(item.getName()))
                .map(MpesaCallbackDto.CallbackItem::getValue)
                .filter(value -> value != null)
                .map(String::valueOf)
                .findFirst()
                .orElse(null);
    }

    private String requireText(String value, String message) {
        if (value == null || value.trim().isEmpty()) {
            throw new ApiException(message, HttpStatus.BAD_REQUEST);
        }
        return value.trim();
    }

    @Transactional
    public void activateSubscription(UUID customerId) {
        subscriptionService.renewOrReactivateSubscription(customerId);
    }
}
