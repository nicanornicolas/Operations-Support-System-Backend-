package com.ikonex.ibs_api.customer.hotspot.payment;

import com.ikonex.ibs_api.customer.hotspot.dto.HotspotPurchaseRequest;
import com.ikonex.ibs_api.customer.hotspot.model.HotspotVoucherPackage;
import com.ikonex.ibs_api.customer.hotspot.service.HotspotPackageService;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentRequest;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentResponse;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotPaymentIntegrationService {

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final HotspotPackageService packageService;
    private final MpesaService mpesaService;

    @Transactional
    public TriggerPaymentResponse initiatePurchase(HotspotPurchaseRequest request) {
        HotspotVoucherPackage pkg = packageService.getPackageById(request.getPackageId());
        
        // Create TriggerPayment record with UUID
        TriggerPayment payment = TriggerPayment.builder()
                .packageId(0) // Dummy ID for legacy field
                .packageUuid(pkg.getId())
                .customerNumber(request.getPhoneNumber())
                .paymentmode("mpesa")
                .issuccessfull(false)
                .build();
        
        TriggerPayment saved = triggerPaymentRepository.save(payment);
        
        // Trigger M-Pesa STK Push
        try {
            mpesaService.initiateStkPush(
                request.getPhoneNumber(),
                pkg.getPrice().toBigInteger().toString(),
                "Hotspot: " + pkg.getName()
            );
            log.info("[Hotspot-Payment] STK Push initiated for {} (Package: {})", 
                request.getPhoneNumber(), pkg.getName());
        } catch (Exception e) {
            log.error("[Hotspot-Payment] STK Push failed: {}", e.getMessage());
        }
        
        return TriggerPaymentResponse.builder()
                .idxno(saved.getIdxno())
                .packageId(0L)
                .packageName(pkg.getName())
                .customerNumber(saved.getCustomerNumber())
                .paymentmode(saved.getPaymentmode())
                .issuccessfull(saved.getIssuccessfull())
                .datecreated(saved.getDatecreated())
                .build();
    }
}
