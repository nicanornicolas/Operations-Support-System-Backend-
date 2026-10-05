package com.ikonex.ibs_api.finance.invoice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.finance.invoice.dto.InvoiceResponse;
import com.ikonex.ibs_api.finance.invoice.dto.InvoiceSummary;
import com.ikonex.ibs_api.finance.invoice.dto.ManualInvoiceRequest;
import com.ikonex.ibs_api.finance.invoice.entity.Invoice;
import com.ikonex.ibs_api.finance.invoice.repository.InvoiceRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvoiceService {

    private static final String STATUS_UNPAID = "UNPAID";
    private static final String STATUS_PAID = "PAID";
    private static final String STATUS_OVERDUE = "OVERDUE";
    private static final String STATUS_CANCELLED = "CANCELLED";

    private final InvoiceRepository invoiceRepository;
    private final ScopedQueryService scopedQueryService;
    private final CustomerUserRepository customerUserRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;

    @Transactional(readOnly = true)
    public Page<InvoiceResponse> pageInvoices(String companyId, String status, Pageable pageable) {
        Specification<Invoice> rlsSpec = scopedQueryService.buildScopeSpecification(companyId, null);
        Specification<Invoice> statusSpec = (root, query, cb) -> {
            if (status == null || status.isBlank()) {
                return cb.conjunction();
            }
            return cb.equal(root.get("status"), status.trim().toUpperCase());
        };
        return invoiceRepository.findAll(rlsSpec.and(statusSpec), pageable).map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public InvoiceResponse getInvoice(Long id) {
        return toResponse(findInvoice(id));
    }

    @Transactional
    public InvoiceResponse createInvoice(ManualInvoiceRequest request) {
        Long customerIdxno = request.getCustomerIdxno();
        if (customerIdxno == null) {
            throw new ApiException("customerIdxno is required", HttpStatus.BAD_REQUEST);
        }
        CustomerUser customer = customerUserRepository.findById(customerIdxno)
                .orElseThrow(() -> new ApiException("Customer not found: " + customerIdxno, HttpStatus.NOT_FOUND));
        if (!inCallerCompany(customer.getCompanyId())) {
            throw new ApiException("Customer not found: " + customerIdxno, HttpStatus.NOT_FOUND);
        }

        PppoeSubscription subscription = resolveSubscription(request, customer);
        String companyId = resolveCompany(customer, subscription, request);
        // the invoice takes the customer's company; a subscription of another company cannot be billed to them
        if (companyId == null || companyId.isBlank()
                || (customer.getCompanyId() != null && !customer.getCompanyId().isBlank()
                        && !companyId.equalsIgnoreCase(customer.getCompanyId()))) {
            throw new ApiException("The subscription does not belong to this customer's company.", HttpStatus.BAD_REQUEST);
        }

        if (companyId == null || companyId.isBlank()) {
            throw new ApiException("No company scope", HttpStatus.BAD_REQUEST);
        }

        PppoePackage pkg = Optional.ofNullable(resolvePackage(subscription, request)).orElse(null);
        String packageName = request.getPackageName() != null && !request.getPackageName().isBlank()
                ? request.getPackageName()
                : (pkg != null ? pkg.getName() : (subscription != null ? "Subscription" : "Invoice"));
        BigDecimal amount = request.getAmount() != null
                ? request.getAmount()
                : (pkg != null && pkg.getPrice() != null ? pkg.getPrice()
                    : BigDecimal.ZERO);
        if (amount.signum() <= 0) {
            throw new ApiException("Invoice amount must be positive", HttpStatus.BAD_REQUEST);
        }
        if (request.getAmount() != null && request.getAmount().scale() > 2) {
            throw new ApiException("Invoice amount must have at most 2 decimal places", HttpStatus.BAD_REQUEST);
        }
        BigDecimal tax = request.getTaxAmount() != null ? request.getTaxAmount() : BigDecimal.ZERO;
        LocalDate dueDate = BusinessTime.nowEat().toLocalDate().plusDays(subscription != null ? 7 : 7);

        Invoice invoice = Invoice.builder()
                .invoiceNumber(generateInvoiceNumber(companyId))
                .companyId(companyId)
                .customerId(resolveCustomerId(customer, subscription))
                .customerIdxno(customerIdxno)
                .subscriptionId(subscription != null ? subscription.getId() : null)
                .packageId(pkg != null ? pkg.getId() : (subscription != null ? subscription.getPackageId() : null))
                .packageName(packageName)
                .amount(amount)
                .taxAmount(tax)
                .status(STATUS_UNPAID)
                .dueDate(dueDate)
                .createdByUsername(SecurityUtils.getCurrentUsername())
                .build();
        Invoice saved = invoiceRepository.save(invoice);
        log.info("[INVOICE] Created {} for customer idxno {} amount {} due {}",
                saved.getInvoiceNumber(), customerIdxno, amount, dueDate);
        return toResponse(saved);
    }

    @Transactional
    public InvoiceResponse markPaid(Long id, String paymentReference) {
        Invoice invoice = findInvoice(id);
        if (STATUS_PAID.equalsIgnoreCase(invoice.getStatus())) {
            throw new ApiException("Invoice " + invoice.getInvoiceNumber() + " is already PAID", HttpStatus.BAD_REQUEST);
        }
        invoice.setStatus(STATUS_PAID);
        invoice.setPaidAt(BusinessTime.nowEat());
        invoice.setPaymentReference(paymentReference != null ? paymentReference : invoice.getPaymentReference());
        Invoice saved = invoiceRepository.save(invoice);
        log.info("[INVOICE] Marked {} PAID", saved.getInvoiceNumber());
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public InvoiceSummary getSummary(String companyId) {
        List<Invoice> invoices = invoiceRepository.findAll(scopedQueryService.buildScopeSpecification(companyId, null));
        LocalDate today = BusinessTime.nowEat().toLocalDate();
        long allCount = invoices.size();
        long pendingCount = 0;
        long overdueCount = 0;
        long paidCount = 0;
        BigDecimal pendingAmount = BigDecimal.ZERO;
        BigDecimal collectedAmount = BigDecimal.ZERO;
        for (Invoice inv : invoices) {
            String status = inv.getStatus();
            if (STATUS_PAID.equalsIgnoreCase(status)) {
                paidCount++;
                collectedAmount = collectedAmount.add(inv.getAmount());
            } else if (inv.getDueDate() != null && inv.getDueDate().isBefore(today)
                    && STATUS_UNPAID.equalsIgnoreCase(status)) {
                overdueCount++;
                pendingAmount = pendingAmount.add(inv.getAmount());
            } else if (STATUS_UNPAID.equalsIgnoreCase(status)) {
                pendingCount++;
                pendingAmount = pendingAmount.add(inv.getAmount());
            }
        }
        return InvoiceSummary.builder()
                .allInvoicesCount(allCount)
                .pendingCount(pendingCount)
                .overdueCount(overdueCount)
                .pendingAmount(pendingAmount)
                .collectedAmount(collectedAmount)
                .paidCount(paidCount)
                .build();
    }

    // ── Resolution helpers ────────────────────────────────────────────────

    private PppoeSubscription resolveSubscription(ManualInvoiceRequest request, CustomerUser customer) {
        if (request.getSubscriptionId() != null) {
            return pppoeSubscriptionRepository.findById(request.getSubscriptionId())
                    .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                    .orElseThrow(() -> new ApiException(
                            "Subscription not found: " + request.getSubscriptionId(), HttpStatus.NOT_FOUND));
        }
        List<PppoeAccount> accounts = request.getAccountId() != null
                ? pppoeAccountRepository.findByCustomerIdxno(customer.getIdxno()).stream()
                        .filter(a -> a.getId().equals(request.getAccountId()))
                        .toList()
                : pppoeAccountRepository.findByCustomerIdxno(customer.getIdxno());
        PppoeAccount account = accounts.isEmpty() ? null : accounts.get(0);
        if (account != null && account.getCustomerId() != null) {
            return pppoeSubscriptionRepository
                    .findByCustomerIdAndStatus(account.getCustomerId(), PppoeSubscriptionStatus.ACTIVE)
                    .stream()
                    .max((s1, s2) -> s1.getCreatedAt().compareTo(s2.getCreatedAt()))
                    .orElse(null);
        }
        return pppoeSubscriptionRepository.findByCustomerIdxno(customer.getIdxno()).stream()
                .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                .max((s1, s2) -> s1.getCreatedAt().compareTo(s2.getCreatedAt()))
                .orElse(null);
    }

    private PppoePackage resolvePackage(PppoeSubscription subscription, ManualInvoiceRequest request) {
        if (subscription == null || subscription.getPackageId() == null) {
            return null;
        }
        return pppoePackageRepository.findById(subscription.getPackageId()).orElse(null);
    }

    private String resolveCompany(CustomerUser customer, PppoeSubscription subscription, ManualInvoiceRequest request) {
        if (subscription != null && subscription.getAccount() != null
                && subscription.getAccount().getCompanyId() != null
                && !subscription.getAccount().getCompanyId().isBlank()) {
            return subscription.getAccount().getCompanyId();
        }
        return customer.getCompanyId();
    }

    private UUID resolveCustomerId(CustomerUser customer, PppoeSubscription subscription) {
        if (subscription != null && subscription.getAccount() != null
                && subscription.getAccount().getCustomerId() != null) {
            return subscription.getAccount().getCustomerId();
        }
        if (customer.getUserid() != null && customer.getUserid().matches("[0-9a-fA-F-]{36}")) {
            try {
                return UUID.fromString(customer.getUserid());
            } catch (IllegalArgumentException ignored) {
                // fall through to idxno-derived id
            }
        }
        return null;
    }

    private String generateInvoiceNumber(String companyId) {
        String year = String.valueOf(BusinessTime.nowEat().getYear());
        int rnd = ThreadLocalRandom.current().nextInt(900000) + 100000;
        return "INV-" + companyId + "-" + year + "-" + rnd;
    }

    /** An invoice of another company is "not found", the same answer as one that does not exist (D-11). */
    private Invoice findInvoice(Long id) {
        Invoice invoice = invoiceRepository.findById(id)
                .orElseThrow(() -> new ApiException("Invoice not found: " + id, HttpStatus.NOT_FOUND));
        if (!inCallerCompany(invoice.getCompanyId())) {
            throw new ApiException("Invoice not found: " + id, HttpStatus.NOT_FOUND);
        }
        return invoice;
    }

    /** True for SYSADMIN viewing all companies; otherwise the record must belong to the caller's company. */
    private boolean inCallerCompany(String recordCompany) {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        return scope == null || scope.equalsIgnoreCase(recordCompany);
    }

    private InvoiceResponse toResponse(Invoice invoice) {
        CustomerUser customer = invoice.getCustomerIdxno() != null
                ? customerUserRepository.findById(invoice.getCustomerIdxno()).orElse(null)
                : null;
        return InvoiceResponse.builder()
                .id(invoice.getId())
                .invoiceNumber(invoice.getInvoiceNumber())
                .companyId(invoice.getCompanyId())
                .customerId(invoice.getCustomerId())
                .customerIdxno(invoice.getCustomerIdxno())
                .customerName(customer != null ? customer.getFullName() : null)
                .customerPhone(customer != null ? customer.getPhoneNumber() : null)
                .subscriptionId(invoice.getSubscriptionId())
                .packageId(invoice.getPackageId())
                .packageName(invoice.getPackageName())
                .amount(invoice.getAmount())
                .taxAmount(invoice.getTaxAmount())
                .status(invoice.getStatus())
                .dueDate(invoice.getDueDate())
                .paidAt(invoice.getPaidAt())
                .paymentReference(invoice.getPaymentReference())
                .createdByUsername(invoice.getCreatedByUsername())
                .createdAt(invoice.getCreatedAt())
                .build();
    }
}