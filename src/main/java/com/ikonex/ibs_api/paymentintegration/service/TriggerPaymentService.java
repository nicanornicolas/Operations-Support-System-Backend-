package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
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
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class TriggerPaymentService {

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final NetPackageRepository netPackageRepository;
    private final MpesaService mpesaService;
    private final CustomerUserRepository customerUserRepository;
    private final CustomerRepository customerRepository;

    @Transactional(noRollbackFor = ApiException.class)
    public TriggerPaymentResponse triggerPayment(TriggerPaymentRequest request) {
        NetPackage netPackage = netPackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException("Package not found with id: " + request.getPackageId(), HttpStatus.NOT_FOUND));
        if (!Boolean.TRUE.equals(netPackage.getActiveStatus())) {
             throw new ApiException("Package is inactive", HttpStatus.BAD_REQUEST);
        }
        String amount = netPackage.getPrice().toBigInteger().toString();
        // R-04: resolve company + station context BEFORE persisting so every
        // trigger_payments row carries company_id (station where resolvable).
        var customerUserOpt = customerUserRepository.findByPhoneNumber(request.getCustomerNumber());
        var customerOpt = customerRepository.findByPhoneNumber(request.getCustomerNumber());
        String companyCode = customerUserOpt
                .map(com.ikonex.ibs_api.customer.entity.CustomerUser::getCompanyId)
                .orElseGet(() -> customerOpt.map(Customer::getCompanyId).orElse(null));
        if (companyCode == null || companyCode.isBlank()) {
            // R-04/R-09: fail fast and clearly — charging a default/legacy merchant
            // without a resolved tenant would be cross-tenant. Do not leave a
            // dangling INITIATING row behind either.
            throw new ApiException("Customer number " + request.getCustomerNumber()
                    + " has no company context; M-Pesa payment cannot be initiated. "
                    + "Link the number to a company/station before paying.", HttpStatus.BAD_REQUEST);
        }
        Long stationId = null;
        String stationCode = customerUserOpt
                .map(com.ikonex.ibs_api.customer.entity.CustomerUser::getStationId)
                .orElse(null);
        if (customerUserOpt.isPresent() && customerUserOpt.get().getStationId() != null) {
            try {
                stationId = Long.valueOf(customerUserOpt.get().getStationId());
            } catch (NumberFormatException e) {
                // non-numeric station id — leave unresolved
            }
        }
        TriggerPayment payment = TriggerPayment.builder()
                .packageId(request.getPackageId().intValue())
                .customerNumber(request.getCustomerNumber())
                .paymentmode("mpesa")
                .issuccessfull(false)
                .status("INITIATING")
                .companyId(companyCode)
                .stationId(stationId)
                .stationCode(stationCode)
                .build();
        TriggerPayment saved = triggerPaymentRepository.save(payment);
        
        // Populate customerId by looking up Customer by phone number
        if (customerOpt.isPresent()) {
            saved.setCustomerId(customerOpt.get().getCustomerId());
            saved = triggerPaymentRepository.save(saved);
        }
        
        try {
            String accountRef = "IBS_HOTSPOT_" + request.getPackageId();
            String transactionDesc = "Hotspot Internet Access";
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
}
