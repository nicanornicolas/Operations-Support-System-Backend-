package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.PppoePaymentRequest;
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
import com.ikonex.ibs_api.customer.service.RadiusUserService;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;

import java.util.List;
import java.util.UUID;
import java.util.Base64;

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
    private final RadiusUserService radiusUserService;
    private final PppoePackageRepository pppoePackageRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final CustomerRepository customerRepository;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAccess companyAccess;
    /** Injected by Spring; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.domain.platformfee.FeeSuspensionGuard feeSuspensionGuard;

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
        // a payment request can only be raised for a customer of the caller's company
        companyAccess.requireOrNotFound(customer.getCompanyId(), "Customer not found");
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
            String accountRef = "IBS_PPPOE_" + (request.getAccountId() != null ? request.getAccountId() : "DEFAULT");
            String transactionDesc = "PPPoE Internet Package";
            var stkResponse = mpesaService.initiateStkPush(
                    request.getPhoneNumber(),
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
        subscriptionService.renewOrReactivateSubscription(payment.getCustomerId());

        // Create FreeRADIUS user for PPPoE authentication
        createPppoeRadiusUser(payment);
    }

    private void createPppoeRadiusUser(PppoePayment payment) {
        PppoeAccount account = payment.getAccount();
        if (account == null) {
            log.warn("No PPPoE account found for payment {}. Skipping RADIUS user creation.", payment.getId());
            return;
        }

        try {
            // Get active subscription (optimized query - Issue 7 fix)
            PppoeSubscription subscription = pppoeSubscriptionRepository
                    .findFirstByCustomerIdAndStatusOrderByCreatedAtDesc(payment.getCustomerId(), PppoeSubscriptionStatus.ACTIVE)
                    .orElse(null);

            // Get rate limit from package
            String rateLimit = null;
            if (subscription != null && subscription.getPackageId() != null) {
                PppoePackage pppoePackage = pppoePackageRepository.findById(subscription.getPackageId()).orElse(null);
                if (pppoePackage != null) {
                    rateLimit = pppoePackage.getMikrotikRateLimit();
                }
            }

            // Calculate expiry from subscription (convert LocalDate to LocalDateTime)
            java.time.LocalDateTime expiry = null;
            if (subscription != null && subscription.getExpiryDate() != null) {
                expiry = subscription.getExpiryDate().atTime(23, 59, 59);
            }

            // Only a password we can decrypt is plaintext. Accounts store a bcrypt hash
            // (PppoeAccountService, CustomerService, client import); sending that as the RADIUS
            // Cleartext-Password locked the customer out on renewal. With no password,
            // RadiusUserService keeps the user's current RADIUS password rows.
            String stored = account.getPasswordHash();
            String password = stored == null || stored.startsWith("$2") ? null : stored;
            if (password != null && isEncrypted(password)) {
                try {
                    password = aesEncryptionUtil.decrypt(password);
                } catch (Exception e) {
                    log.error("Failed to decrypt password for account {}: {}; keeping its current RADIUS password",
                            account.getUsername(), e.getMessage());
                    password = null;
                }
            }

            // Create RADIUS user
            radiusUserService.createUser(
                    account.getUsername(),
                    password,
                    rateLimit,
                    expiry
            );

            log.info("[RADIUS] Created RADIUS user for PPPoE account: {} with expiry: {}",
                    account.getUsername(), expiry);
        } catch (Exception e) {
            log.error("[RADIUS] Failed to create RADIUS user for PPPoE account {}: {}",
                    account.getUsername(), e.getMessage(), e);
            // Mark payment with RADIUS provisioning failure (optional - depends on business requirements)
            // For now, we log the error and continue - payment is still completed
        }
    }

    private boolean isEncrypted(String text) {
        // Simple heuristic: encrypted text is typically Base64 and longer than 20 chars
        if (text == null || text.length() < 20) {
            return false;
        }
        try {
            Base64.getDecoder().decode(text);
            return true;
        } catch (Exception e) {
            return false;
        }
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
