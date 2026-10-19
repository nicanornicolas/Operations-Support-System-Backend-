package com.ikonex.ibs_api.finance.refund.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.finance.refund.dto.RefundRequest;
import com.ikonex.ibs_api.finance.refund.dto.RefundView;
import com.ikonex.ibs_api.finance.refund.entity.Refund;
import com.ikonex.ibs_api.finance.refund.enums.RefundStatus;
import com.ikonex.ibs_api.finance.refund.repository.RefundRepository;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Refunds. A refund is raised against one successful payment and copies that payment's
 * company, service and router, so the ledger, and through it the router owner's income
 * for the month, goes down by the refunded amount when the refund is processed.
 * <p>
 * Raising a refund records the request; processing it is the statement that the money
 * went back to the customer, and is what posts to the ledger. Nothing here sends money.
 * </p>
 */
@Service
@RequiredArgsConstructor
public class RefundService {

    public static final String PAYMENT_HOTSPOT = "HOTSPOT";
    public static final String PAYMENT_PPPOE = "PPPOE";

    private final RefundRepository refundRepository;
    private final TriggerPaymentRepository triggerPaymentRepository;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final AccountingService accountingService;
    private final CompanyAccess companyAccess;
    private final AuditLogService auditLogService;
    private final com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository netPackageRepository;

    @Transactional
    public RefundView request(RefundRequest request) {
        String type = request.paymentType().trim().toUpperCase();
        Refund refund = switch (type) {
            case PAYMENT_HOTSPOT -> fromHotspotPayment(request);
            case PAYMENT_PPPOE -> fromPppoePayment(request);
            default -> throw new ApiException("paymentType must be HOTSPOT or PPPOE.", HttpStatus.BAD_REQUEST);
        };
        refund.setRequestedBy(SecurityUtils.getCurrentUsername());
        Refund saved = refundRepository.save(refund);
        audit("CREATE", "Refund of " + saved.getAmount() + " raised against " + type + " payment " + saved.getPaymentId());
        return RefundView.of(saved);
    }

    /** The money has gone back to the customer: post it to the ledger. Done once. */
    @Transactional
    public RefundView process(UUID refundId) {
        Refund refund = refundRepository.findById(refundId)
                .orElseThrow(() -> new ApiException("Refund not found", HttpStatus.NOT_FOUND));
        companyAccess.requireOrNotFound(refund.getCompanyId(), "Refund not found");
        if (refund.getStatus() == RefundStatus.PROCESSED) {
            return RefundView.of(refund);
        }
        if (refund.getPaymentId() == null) {
            throw new ApiException("This refund names no payment, so it cannot be posted to the ledger.",
                    HttpStatus.CONFLICT);
        }
        accountingService.postRefund(refund.getId(), refund.getAmount(), FinancialDimensions.builder()
                .companyId(refund.getCompanyId())
                .routerId(refund.getRouterId())
                .serviceType(refund.getServiceType())
                .customerId(refund.getCustomerIdxno())
                .transactionId(refund.getPaymentId())
                .build());
        refund.setStatus(RefundStatus.PROCESSED);
        refund.setProcessedAt(BusinessTime.nowEat());
        refund.setProcessedBy(SecurityUtils.getCurrentUsername());
        audit("UPDATE", "Refund " + refund.getId() + " of " + refund.getAmount() + " processed and posted to the ledger");
        return RefundView.of(refundRepository.save(refund));
    }

    @Transactional(readOnly = true)
    public List<RefundView> list() {
        SecurityUtils.DataScope scope = SecurityUtils.currentDataScope();
        List<Refund> refunds = switch (scope.level()) {
            case ALL -> refundRepository.findAllByOrderByCreatedAtDesc();
            case COMPANY, STATION -> refundRepository.findByCompanyIdIgnoreCaseOrderByCreatedAtDesc(scope.companyId());
            case NONE -> List.<Refund>of();
        };
        return refunds.stream().map(RefundView::of).toList();
    }

    private Refund fromHotspotPayment(RefundRequest request) {
        TriggerPayment payment = triggerPaymentRepository.findById(request.paymentId())
                .orElseThrow(() -> new ApiException("Payment not found", HttpStatus.NOT_FOUND));
        companyAccess.requireOrNotFound(payment.getCompanyId(), "Payment not found");
        if (!Boolean.TRUE.equals(payment.getIssuccessfull())) {
            throw new ApiException("Only a successful payment can be refunded.", HttpStatus.CONFLICT);
        }
        requireWithin(PAYMENT_HOTSPOT, payment.getId(), payment.getAmount(), request.amount());
        return Refund.builder()
                .paymentType(PAYMENT_HOTSPOT).paymentId(payment.getId())
                // a TV purchase is a hotspot-side sale with its own income account
                .serviceType(isTv(payment) ? "TV" : "HOTSPOT")
                .routerId(payment.getRouterId())
                .companyId(payment.getCompanyId())
                .stationId(payment.getStationCode())
                .customerId(payment.getCustomerId()).customerIdxno(payment.getCustomerIdxno())
                .amount(request.amount()).reason(request.reason().trim())
                .build();
    }

    private Refund fromPppoePayment(RefundRequest request) {
        PppoePayment payment = pppoePaymentRepository.findById(request.paymentId())
                .orElseThrow(() -> new ApiException("Payment not found", HttpStatus.NOT_FOUND));
        String company = payment.getAccount() != null ? payment.getAccount().getCompanyId() : null;
        if (company == null || company.isBlank()) {
            throw new ApiException("This payment is not linked to a PPPoE account, so its company and router are "
                    + "unknown. It cannot be refunded here.", HttpStatus.CONFLICT);
        }
        companyAccess.requireOrNotFound(company, "Payment not found");
        if (payment.getStatus() != PppoePaymentStatus.COMPLETED) {
            throw new ApiException("Only a completed payment can be refunded.", HttpStatus.CONFLICT);
        }
        requireWithin(PAYMENT_PPPOE, payment.getId(), payment.getAmount(), request.amount());
        return Refund.builder()
                .paymentType(PAYMENT_PPPOE).paymentId(payment.getId())
                .serviceType("PPPOE")
                .routerId(payment.getAccount().getNetworkDeviceId())
                .companyId(company)
                .customerId(payment.getCustomerId()).customerIdxno(payment.getCustomerIdxno())
                .amount(request.amount()).reason(request.reason().trim())
                .build();
    }

    /** TV when the payment bought a TV entitlement or a package of the TV category. */
    private boolean isTv(TriggerPayment payment) {
        if (payment.getTvEntitlementId() != null) {
            return true;
        }
        if (payment.getPackageId() == null) {
            return false;
        }
        return netPackageRepository.findById(payment.getPackageId().longValue())
                .map(pkg -> com.ikonex.ibs_api.systemsetup.service.NetPackageGuard.productOf(pkg)
                        == com.ikonex.ibs_api.systemsetup.service.NetPackageGuard.Product.TV)
                .orElse(false);
    }

    /** Refunds of one payment can never add up to more than the payment. */
    private void requireWithin(String type, UUID paymentId, BigDecimal paid, BigDecimal asked) {
        BigDecimal already = refundRepository.sumByPayment(type, paymentId);
        BigDecimal left = (paid == null ? BigDecimal.ZERO : paid).subtract(already == null ? BigDecimal.ZERO : already);
        if (asked.compareTo(left) > 0) {
            throw new ApiException("The refund is more than what is left of this payment (" + left.max(BigDecimal.ZERO)
                    + " of " + paid + ").", HttpStatus.CONFLICT);
        }
    }

    private void audit(String action, String description) {
        auditLogService.log(SecurityUtils.getCurrentUsername(), "FINANCE", "Refund", action, description, "REFUND", true);
    }
}
