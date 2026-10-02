package com.ikonex.ibs_api.domain.reconciliation.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentGatewayEvent;
import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentIntent;
import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentIntentStatus;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrder;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrderStatus;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.reconciliation.event.PaymentSettledEvent;
import com.ikonex.ibs_api.domain.reconciliation.repository.PaymentGatewayEventRepository;
import com.ikonex.ibs_api.domain.reconciliation.repository.PaymentIntentRepository;
import com.ikonex.ibs_api.domain.reconciliation.repository.ServiceOrderRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CommercialReconciliationEngine {

    private final PaymentIntentRepository paymentIntentRepository;
    private final PaymentGatewayEventRepository paymentGatewayEventRepository;
    private final ServiceOrderRepository serviceOrderRepository;
    private final AccountingService accountingService;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;
    private final CompanyRepository companyRepository;

    @Transactional
    public void reconcileMpesaCallback(String checkoutRequestId, Integer resultCode, String resultDescription,
                                      String receiptNumber, BigDecimal amount, String phoneNumber,
                                      LocalDateTime transactionDate, String rawPayload) {
        log.info("Processing M-Pesa callback for checkoutRequestId: {}", checkoutRequestId);

        PaymentIntent intent = paymentIntentRepository.findByCheckoutRequestId(checkoutRequestId).orElse(null);

        if (intent == null) {
            log.warn("PaymentIntent not found for checkoutRequestId: {}, saving orphan event", checkoutRequestId);
            saveOrphanEvent(checkoutRequestId, resultCode, resultDescription, receiptNumber, amount,
                    phoneNumber, transactionDate, rawPayload);
            return;
        }

        if (intent.getStatus() == PaymentIntentStatus.SUCCESS) {
            log.info("PaymentIntent {} already processed successfully, skipping", intent.getId());
            return;
        }

        PaymentGatewayEvent event = savePaymentGatewayEvent(intent, checkoutRequestId, resultCode, resultDescription,
                receiptNumber, amount, phoneNumber, transactionDate, rawPayload);

        if (resultCode != 0) {
            log.warn("Payment failed for intent {}: {}", intent.getId(), resultDescription);
            intent.setStatus(PaymentIntentStatus.FAILED);
            paymentIntentRepository.save(intent);
            return;
        }

        ServiceOrder order = intent.getServiceOrder();
        if (order == null) {
            log.error("ServiceOrder not found for PaymentIntent {}", intent.getId());
            return;
        }

        try {
            // Fail loudly rather than posting an unscoped settlement. The previous
            // .orElse(order.getCompanyId().toString()) wrote a UUID into
            // account_postings.company_id, which holds a company CODE (varchar(50)).
            // Such a row matches no companies.code, so it is invisible in every
            // company-scoped ledger view and sync_tenant_from_company_code leaves
            // tenant_id NULL. Nothing about the posting looks wrong from the ledger's
            // perspective -- the money just silently disappears from reporting.
            String companyCode = companyRepository.findById(order.getCompanyId())
                .map(Company::getCode)
                .orElseThrow(() -> new ApiException(
                        "Cannot resolve company for order " + order.getId()
                            + " (companyId " + order.getCompanyId()
                            + "); refusing to post an unscoped M-Pesa settlement.",
                        HttpStatus.INTERNAL_SERVER_ERROR));

            FinancialDimensions dimensions = FinancialDimensions.builder()
                    .companyId(companyCode)
                    .stationId(order.getStationId())
                    .routerId(order.getRouterId())
                    .serviceType(order.getServiceType() != null ? order.getServiceType().name() : "GENERIC")
                    .packageId(order.getPackageId())
                    .pppoePackageId(order.getPppoePackageId())
                    .customerId(order.getCustomerId())
                    .transactionId(event.getId())
                    .build();

            accountingService.postPaymentSettlement(
                    event.getId(),
                    "MPESA_RECEIPT",
                    amount,
                    dimensions,
                    getRevenueAccountCode(order.getServiceType())
            );

            intent.setStatus(PaymentIntentStatus.SUCCESS);
            paymentIntentRepository.save(intent);

            order.setStatus(ServiceOrderStatus.PAID);
            serviceOrderRepository.save(order);

             PaymentSettledEvent settledEvent = PaymentSettledEvent.builder()
                     .serviceOrderId(order.getId())
                     .orderNumber(order.getOrderNumber())
                     .paymentIntentId(intent.getId())
                     .paymentGatewayEventId(event.getId())
                     .customerId(order.getCustomerId())
                     .packageId(order.getPackageId())
                     .pppoePackageId(order.getPppoePackageId())
                     .serviceType(order.getServiceType())
                     .amount(amount)
                     .mpesaReceiptNumber(receiptNumber)
                     .companyId(order.getCompanyId())
                     .stationId(order.getStationId())
                     .routerId(order.getRouterId())
                     .settledAt(BusinessTime.nowEat())
                     .macAddress(intent.getMacAddress())
                     .ipAddress(intent.getIpAddress())
                     .build();

            eventPublisher.publishEvent(settledEvent);
            log.info("PaymentSettledEvent published for order {}", order.getId());

        } catch (Exception e) {
            log.error("Failed to process payment settlement for intent {}: {}", intent.getId(), e.getMessage(), e);
            throw e;
        }
    }

    private PaymentGatewayEvent saveOrphanEvent(String checkoutRequestId, Integer resultCode, String resultDescription,
                                               String receiptNumber, BigDecimal amount, String phoneNumber,
                                               LocalDateTime transactionDate, String rawPayload) {
        PaymentGatewayEvent event = PaymentGatewayEvent.builder()
                .checkoutRequestId(checkoutRequestId)
                .resultCode(resultCode)
                .resultDescription(resultDescription)
                .receiptNumber(receiptNumber)
                .amount(amount)
                .phoneNumber(phoneNumber)
                .transactionDate(transactionDate)
                .rawPayload(rawPayload)
                .provider("MPESA")
                .build();

        try {
            return paymentGatewayEventRepository.save(event);
        } catch (DataIntegrityViolationException e) {
            log.warn("Duplicate receipt number detected for orphan event: {}", receiptNumber);
            return paymentGatewayEventRepository.findByReceiptNumber(receiptNumber)
                    .orElseThrow(() -> new IllegalStateException("Failed to save or find event for receipt: " + receiptNumber));
        }
    }

    private PaymentGatewayEvent savePaymentGatewayEvent(PaymentIntent intent, String checkoutRequestId,
                                                       Integer resultCode, String resultDescription,
                                                       String receiptNumber, BigDecimal amount,
                                                       String phoneNumber, LocalDateTime transactionDate,
                                                       String rawPayload) {
        PaymentGatewayEvent event = PaymentGatewayEvent.builder()
                .checkoutRequestId(checkoutRequestId)
                .merchantRequestId(intent.getMerchantRequestId())
                .resultCode(resultCode)
                .resultDescription(resultDescription)
                .receiptNumber(receiptNumber)
                .amount(amount)
                .phoneNumber(phoneNumber)
                .transactionDate(transactionDate)
                .rawPayload(rawPayload)
                .provider(intent.getProvider())
                .build();

        try {
            return paymentGatewayEventRepository.save(event);
        } catch (DataIntegrityViolationException e) {
            log.warn("Duplicate receipt number detected: {}, returning existing event", receiptNumber);
            return paymentGatewayEventRepository.findByReceiptNumber(receiptNumber)
                    .orElseThrow(() -> new IllegalStateException("Failed to save or find event for receipt: " + receiptNumber));
        }
    }

    private String getRevenueAccountCode(ServiceType serviceType) {
        // Canonical GAAP codes only: the alias rows (HOTSPOT_REVENUE, GENERIC_REVENUE)
        // exist in the seed/COA but postings must land on numeric codes after the
        // canonicalization migration, so the auto-heal write path stays in lock-step
        // with AccountingService's canonical resolver.
        if (serviceType == null) {
            return "4100";
        }
        return switch (serviceType) {
            case PPPOE -> "4200";
            case TV -> "4130";
            default -> "4100";
        };
    }
}
