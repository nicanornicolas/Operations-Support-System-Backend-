package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.PppoePaymentRequest;
import com.ikonex.ibs_api.customer.dto.PppoePaymentStatusResponse;
import com.ikonex.ibs_api.customer.dto.PppoeStkPushResponse;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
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
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.entity.PppoePackage;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final MpesaService mpesaService;
    private final SubscriptionService subscriptionService;
    private final CustomerUserRepository customerUserRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final AccountingService accountingService;
    private final PppoePackageRepository pppoePackageRepository;
    private final CustomerRepository customerRepository;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAccess companyAccess;
    /** Injected by Spring; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.domain.platformfee.FeeSuspensionGuard feeSuspensionGuard;

    // noRollbackFor: a prompt that could not be sent is reported to the caller, and its FAILED row is kept
    @Transactional(noRollbackFor = ApiException.class)
    public PppoeStkPushResponse initiateStkPush(PppoePaymentRequest request) {
        if (request.getCustomerId() == null) {
            throw new ApiException("Customer is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getAmount() == null || request.getAmount().signum() <= 0) {
            throw new ApiException("Payment amount must be greater than zero", HttpStatus.BAD_REQUEST);
        }
        // a number M-Pesa cannot use is refused here, not after a failed prompt
        String payerPhone = com.ikonex.ibs_api.common.util.PhoneUtil.toKenyanMobile(request.getPhoneNumber());
        if (payerPhone == null) {
            throw new com.ikonex.ibs_api.common.exception.CodedApiException("INVALID_PHONE",
                    "That is not a mobile number. Enter the M-Pesa number like 0712345678.", HttpStatus.BAD_REQUEST);
        }
        subscriptionService.validatePppoeCustomer(request.getCustomerId());

        CustomerUser customer = customerUserRepository.findByUserid(request.getCustomerId().toString())
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
        // a payment request can only be raised for a customer of the caller's company
        companyAccess.requireOrNotFound(customer.getCompanyId(), "Customer not found");
        requireOwnerWhenCustomerRole(customer, "Customer not found");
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
        // no renewal on a router (or company) suspended for unpaid system fees
        if (feeSuspensionGuard != null) {
            feeSuspensionGuard.requireSalesAllowed(account != null ? account.getNetworkDeviceId() : null,
                    customer.getCompanyId());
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
            // the subscription the settlement renews: the latest one not cancelled, expired or not
            List<PppoeSubscription> candidates = account != null
                    ? pppoeSubscriptionRepository.findByAccount_Id(account.getId())
                    : pppoeSubscriptionRepository.findByCustomerId(request.getCustomerId());
            subscription = candidates.stream()
                    .filter(s -> s.getCustomerId().equals(request.getCustomerId()))
                    .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                    .max((s1, s2) -> s1.getCreatedAt().compareTo(s2.getCreatedAt()))
                    .orElse(null);
        }
        if (subscription == null) {
            // a payment renews a package: taking money with nothing to renew cannot be settled
            throw new ApiException("Assign a package to this customer before requesting a payment.", HttpStatus.BAD_REQUEST);
        }
        // packages created before prices were recorded have none: any amount is accepted for them
        BigDecimal price = pppoePackageRepository.findById(subscription.getPackageId())
                .map(PppoePackage::getPrice)
                .orElse(null);
        if (price != null && request.getAmount().compareTo(price) < 0) {
            throw new ApiException("The amount is less than the package price of KES " + price.toPlainString() + ".",
                    HttpStatus.BAD_REQUEST);
        }

        PppoePayment payment = PppoePayment.builder()
                .customerId(request.getCustomerId())
                .customerIdxno(customerIdxno)
                .account(account)
                .subscription(subscription)
                .phoneNumber(payerPhone)
                .amount(request.getAmount())
                .status(PppoePaymentStatus.PENDING)
                .isActive(true)
                .build();

        PppoePayment savedPayment = pppoePaymentRepository.save(payment);
        log.info("Saved PPPoE payment record: {}", savedPayment.getId());

        try {
            // Use existing MpesaService for real STK Push
            String accountRef = "IBS_PPPOE_" + (request.getAccountId() != null ? request.getAccountId() : "DEFAULT");
            String transactionDesc = "PPPoE Internet Package";
            var stkResponse = mpesaService.initiateStkPush(
                    payerPhone,
                    request.getAmount().toBigInteger().toString(),
                    accountRef,
                    transactionDesc,
                    customer.getCompanyId()
            );
            if (stkResponse == null || stkResponse.getCheckoutRequestID() == null || stkResponse.getCheckoutRequestID().isBlank()) {
                throw new ApiException("M-Pesa did not return a CheckoutRequestID", HttpStatus.BAD_GATEWAY);
            }
            savedPayment.setCheckoutRequestId(stkResponse.getCheckoutRequestID());
            pppoePaymentRepository.save(savedPayment);
            log.info("STK Push sent successfully for payment {}: CheckoutRequestID: {}", savedPayment.getId(), stkResponse.getCheckoutRequestID());
            return PppoeStkPushResponse.builder()
                    .paymentId(savedPayment.getId())
                    .checkoutRequestId(savedPayment.getCheckoutRequestId())
                    .status(savedPayment.getStatus().name())
                    .build();
        } catch (Exception e) {
            log.error("Failed to initiate STK Push for payment {}: {}", savedPayment.getId(), e.getMessage(), e);
            savedPayment.setStatus(PppoePaymentStatus.FAILED);
            pppoePaymentRepository.save(savedPayment);
            throw new ApiException("The M-Pesa payment prompt could not be sent. Check the company's M-Pesa settings and try again.",
                    HttpStatus.BAD_GATEWAY);
        }
    }

    /** A customer-role caller (05 / CUSTOMER) can act only on their own record; staff are not affected. */
    private void requireOwnerWhenCustomerRole(CustomerUser owner, String notFoundMessage) {
        var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller != null && (com.ikonex.ibs_api.security.SecurityUtils.ROLE_CUSTOMER.equals(caller.getRole())
                || "CUSTOMER".equalsIgnoreCase(caller.getRole()))
                && (owner == null || owner.getUsername() == null || !owner.getUsername().equalsIgnoreCase(caller.getUsername()))) {
            throw new ApiException(notFoundMessage, HttpStatus.NOT_FOUND);
        }
    }

    /**
     * Status of one payment. Another company's payment is answered like a missing one, and a
     * customer (role 05) can only read their own.
     */
    @Transactional(readOnly = true)
    public PppoePaymentStatusResponse getPaymentStatus(UUID paymentId) {
        PppoePayment payment = pppoePaymentRepository.findById(paymentId)
                .orElseThrow(() -> new ApiException("Payment not found", HttpStatus.NOT_FOUND));
        CustomerUser owner = customerUserRepository.findByUserid(payment.getCustomerId().toString()).orElse(null);
        if (payment.getTenantId() != null) {
            companyAccess.requireTenantOrNotFound(payment.getTenantId(), "Payment not found");
        } else {
            companyAccess.requireOrNotFound(owner != null ? owner.getCompanyId() : null, "Payment not found");
        }
        requireOwnerWhenCustomerRole(owner, "Payment not found");
        return PppoePaymentStatusResponse.builder()
                .id(payment.getId())
                .customerId(payment.getCustomerId())
                .checkoutRequestId(payment.getCheckoutRequestId())
                .mpesaReceipt(payment.getMpesaReceipt())
                .phoneNumber(payment.getPhoneNumber())
                .amount(payment.getAmount())
                .status(payment.getStatus() != null ? payment.getStatus().name() : null)
                .createdAt(payment.getCreatedAt())
                .updatedAt(payment.getUpdatedAt())
                .build();
    }

    @Transactional
    public void handleCallback(MpesaCallbackDto callbackDto) {
        MpesaCallbackDto.StkCallback stkCallback = extractStkCallback(callbackDto);
        String checkoutRequestId = requireText(stkCallback.getCheckoutRequestID(), "CheckoutRequestID is required");

        // M-Pesa can deliver a callback more than once. The row lock makes a second delivery
        // wait for the first, and the status it then reads is the committed one.
        String lockedStatus = pppoePaymentRepository.lockStatusByCheckoutRequestId(checkoutRequestId)
                .orElseThrow(() -> new ApiException("Payment not found for checkout request: " + checkoutRequestId, HttpStatus.NOT_FOUND));
        if (PppoePaymentStatus.COMPLETED.name().equals(lockedStatus)) {
            upgradeProvisionalReceipt(checkoutRequestId, stkCallback);
            log.info("PPPoE M-Pesa callback for {} ignored: the payment is already settled", checkoutRequestId);
            return;
        }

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
        if (payment.getStatus() == PppoePaymentStatus.COMPLETED) {
            return;     // settled once already
        }

        completePayment(payment, trimmedReceipt);
    }

    /**
     * The recovery sweep settles a paid payment whose STK query had no receipt under "STKQ-<checkoutRequestId>".
     * When the real callback finally arrives, record the real receipt on that row (nothing else changes:
     * the renewal and the ledger entry were already done once).
     */
    private void upgradeProvisionalReceipt(String checkoutRequestId, MpesaCallbackDto.StkCallback stkCallback) {
        if (stkCallback.getResultCode() == null || stkCallback.getResultCode() != 0) {
            return;
        }
        String real = extractMetadataValue(stkCallback, "MpesaReceiptNumber");
        if (real == null || real.isBlank() || real.startsWith("STKQ-")) {
            return;
        }
        pppoePaymentRepository.findByCheckoutRequestId(checkoutRequestId)
                .filter(p -> p.getMpesaReceipt() != null && p.getMpesaReceipt().startsWith("STKQ-"))
                .ifPresent(p -> {
                    log.info("PPPoE payment {}: provisional receipt {} replaced by the real receipt {}",
                            p.getId(), p.getMpesaReceipt(), real);
                    p.setMpesaReceipt(real.trim());
                    pppoePaymentRepository.save(p);
                });
    }

    private void completePayment(PppoePayment payment, String mpesaReceipt) {
        String trimmedReceipt = requireText(mpesaReceipt, "MpesaReceiptNumber is required");

        subscriptionService.validatePppoeCustomer(payment.getCustomerId());
        payment.setStatus(PppoePaymentStatus.COMPLETED);
        payment.setMpesaReceipt(trimmedReceipt);
        payment = pppoePaymentRepository.saveAndFlush(payment);

        // Post to dimensional ledger with PPPoE dimensions
        String companyId;
        Long stationId;
        Long routerId;
        if (payment.getAccount() != null) {
            PppoeAccount account = payment.getAccount();
            companyId = account.getCompanyId();
            stationId = account.getStationId();
            routerId = account.getNetworkDeviceId();
        } else {
            // R-03: account-less legacy payments resolve company from the paying
            // customer; fail closed (never post a NULL-company ledger row).
            Customer customer = payment.getCustomerId() != null
                    ? customerRepository.findByCustomerId(payment.getCustomerId()).orElse(null)
                    : null;
            companyId = customer != null ? customer.getCompanyId() : null;
            stationId = null;
            routerId = null;
        }
        if (companyId == null || companyId.isBlank()) {
            throw new ApiException("No company context for payment " + payment.getId(), HttpStatus.BAD_REQUEST);
        }
        FinancialDimensions dimensions = FinancialDimensions.builder()
                .companyId(companyId)
                .stationId(stationId)
                .routerId(routerId)
                .customerId(payment.getCustomerIdxno())
                .serviceType("PPPOE")
                .packageId(payment.getSubscription() != null && payment.getSubscription().getPackageId() != null ?
                         foldUuidToLong(payment.getSubscription().getPackageId()) : null)
                .pppoePackageId(payment.getSubscription() != null ?
                          payment.getSubscription().getPackageId() : null)
                .transactionId(payment.getId())
                .build();

        accountingService.postPaymentSettlement(
                payment.getId(),
                "MPESA_PPPOE",
                payment.getAmount(),
                dimensions,
                "4200"
        );
        log.info("[LEDGER] Posted PPPoE payment {} to ledger", payment.getId());

        UUID accountId = payment.getAccount() != null ? payment.getAccount().getId() : null;
        UUID subscriptionId = payment.getSubscription() != null ? payment.getSubscription().getId() : null;
        subscriptionService.renewOrReactivateSubscriptionForPayment(payment.getCustomerId(), accountId, subscriptionId);
        eventPublisher.publishEvent(new com.ikonex.ibs_api.paymentintegration.event.PaymentConfirmedEvent(
                payment.getPhoneNumber(), companyId, payment.getAmount(), trimmedReceipt, "PPPOE", payment.getCustomerIdxno()));
    }

    /**
     * Fold a UUID into a deterministic Long so it fits into FinancialDimensions.packageId (Long).
     * XORs the most-significant and least-significant bits, preserving uniqueness in practice.
     */
    private Long foldUuidToLong(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        return uuid.getMostSignificantBits() ^ uuid.getLeastSignificantBits();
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
