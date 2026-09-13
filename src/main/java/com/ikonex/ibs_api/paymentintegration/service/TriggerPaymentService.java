package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentRequest;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentResponse;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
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
    private final AccountingService accountingService;
    private final CustomerUserRepository customerUserRepository;
    private final CustomerRepository customerRepository;
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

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
        
        // Populate customerId by looking up Customer by phone number
        java.util.Optional<Customer> customerOpt = customerRepository.findByPhoneNumber(request.getCustomerNumber());
        if (customerOpt.isPresent()) {
            saved.setCustomerId(customerOpt.get().getCustomerId());
            saved = triggerPaymentRepository.save(saved);
        }
        
        try {
            String accountRef = "IBS_HOTSPOT_" + request.getPackageId();
            String transactionDesc = "Hotspot Internet Access";
            String companyCode = customerUserRepository.findByPhoneNumber(request.getCustomerNumber())
                    .map(com.ikonex.ibs_api.customer.entity.CustomerUser::getCompanyId)
                    .orElse(null);
            StkPushResponseDto stkResponse = mpesaService.initiateStkPush(
                    request.getCustomerNumber(), amount, accountRef, transactionDesc, companyCode);
            log.info("STK Push sent. CheckoutRequestID: {}", stkResponse.getCheckoutRequestID());
            if (stkResponse != null && stkResponse.getCheckoutRequestID() != null) {
                saved.setCheckoutRequestId(stkResponse.getCheckoutRequestID());
                saved = triggerPaymentRepository.save(saved);
            }
        } catch (Exception e) {
            if (!(e instanceof ApiException)) {
                saved.setStatus("INITIATION_FAILED");
                triggerPaymentRepository.save(saved);
            }
            log.error("STK Push failed for payment {}: {}", saved.getId(), e.getMessage(), e);
            if (e instanceof ApiException apiException) {
                throw apiException;
            }
            throw new ApiException("Unable to initiate M-Pesa STK push", HttpStatus.BAD_GATEWAY);
        }
        return toResponse(saved, netPackage.getPackageName());
    }

    @Transactional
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

        String checkoutRequestId = stkCallback.getCheckoutRequestID();
        java.util.Optional<TriggerPayment> paymentOpt = java.util.Optional.empty();

        if (checkoutRequestId != null && !checkoutRequestId.trim().isEmpty()) {
            paymentOpt = triggerPaymentRepository.findByCheckoutRequestId(checkoutRequestId);
        }

        if (paymentOpt.isEmpty() && finalPhone != null) {
            String last9 = finalPhone.substring(Math.max(0, finalPhone.length() - 9));
            paymentOpt = triggerPaymentRepository.findOldestUnsuccessfulByPhoneLast9(last9);
            if (paymentOpt.isPresent() && checkoutRequestId != null) {
                paymentOpt.get().setCheckoutRequestId(checkoutRequestId);
            }
        }

        paymentOpt.ifPresent(p -> {
            p.setIssuccessfull(isSuccessful);
            p.setMerchantRequestId(stkCallback.getMerchantRequestID());
            log.info("Payment {} marked issuccessfull={}", p.getId(), isSuccessful);
       
            if (isSuccessful && finalPhone != null) {
                if (finalMpesaRef == null || finalMpesaRef.isBlank()) {
                    throw new ApiException("Successful M-Pesa callback missing receipt", HttpStatus.BAD_REQUEST);
                }
                BigDecimal resolvedAmount = finalAmount;
                if ((resolvedAmount == null || resolvedAmount.signum() <= 0) && p.getPackageId() != null) {
                    // Metadata-less STK Query callback: fall back to the package price
                    // (STK push price == package price at initiation) instead of
                    // dropping a confirmed successful receipt from the ledger.
                    NetPackage netPackage = netPackageRepository.findById(p.getPackageId().longValue()).orElse(null);
                    if (netPackage != null) {
                        resolvedAmount = netPackage.getPrice();
                    }
                }
                if (resolvedAmount == null || resolvedAmount.signum() <= 0) {
                    throw new ApiException("Successful M-Pesa callback missing amount", HttpStatus.BAD_REQUEST);
                }
                p.setAmount(resolvedAmount);
                p.setMpesaReceipt(finalMpesaRef);
                final BigDecimal ledgerAmount = resolvedAmount;
                p.setUpdatedAt(LocalDateTime.now(EAT_ZONE));
                triggerPaymentRepository.saveAndFlush(p);
                accountingService.postMpesaReceipt(p, ledgerAmount, finalMpesaRef);
                hotspotSessionService.activateSession(finalPhone, finalMpesaRef, ledgerAmount, p.getId()).ifPresent(session -> {
                    p.setVoucherCode(session.getVoucherCode());
                    triggerPaymentRepository.save(p);
                    log.info("Hotspot session activated after ledger posting. voucher={}, phoneLast4={}, ref={}",
                            session.getVoucherCode(), last4(finalPhone), finalMpesaRef);
                });
            } else {
                triggerPaymentRepository.save(p);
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
                .id(payment.getId())
                .packageId(payment.getPackageId().longValue())
                .packageName(packageName)
                .customerNumber(payment.getCustomerNumber())
                .paymentmode(payment.getPaymentmode())
                .issuccessfull(payment.getIssuccessfull())
                .datecreated(payment.getDatecreated())
                .voucherCode(payment.getVoucherCode())
                .checkoutRequestId(payment.getCheckoutRequestId())
                .status(payment.getStatus())
                .amount(payment.getAmount())
                .mpesaReceipt(payment.getMpesaReceipt())
                .updatedAt(payment.getUpdatedAt())
                .build();
    }

    private String normalizePhone(String phone) {
        if (phone == null) return null;
        if (phone.startsWith("254"))  return "0" + phone.substring(3);
        if (phone.startsWith("+254")) return "0" + phone.substring(4);
        return phone;
    }

    private String last4(String phone) {
        if (phone == null || phone.length() <= 4) {
            return phone;
        }
        return phone.substring(phone.length() - 4);
    }
}
