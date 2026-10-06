package com.ikonex.ibs_api.finance.invoice.scheduler;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.finance.invoice.entity.Invoice;
import com.ikonex.ibs_api.finance.invoice.repository.InvoiceRepository;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.concurrent.ThreadLocalRandom;
import java.util.UUID;

/**
 * Pro-forma invoice generation for PPPoE subscriptions whose expiry lands
 * {@value #LOOKAHEAD_DAYS} days out. Document-only: it never posts GL and never
 * disconnects service. Disabled in tests via {@code invoice.scheduler.enabled=false}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "invoice.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class InvoiceGenerationScheduler {

    static final int LOOKAHEAD_DAYS = 7;

    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final InvoiceRepository invoiceRepository;
    private final CustomerRepository customerRepository;
    private final TenantRunner tenantRunner;
    private final TransactionTemplate transactionTemplate;

    @Scheduled(cron = "0 0 1 * * *", zone = "Africa/Nairobi")
    public void generateProFormaInvoices() {
        LocalDate targetDueDate = BusinessTime.nowEat().toLocalDate().plusDays(LOOKAHEAD_DAYS);
        // the transaction starts inside the company binding, so its connection carries that company
        tenantRunner.forEachTenant("job:invoice-generation", company -> transactionTemplate
                .executeWithoutResult(status -> generateProFormaInvoices(company, targetDueDate)));
    }

    private void generateProFormaInvoices(Company company, LocalDate targetDueDate) {
        int generated = 0;
        int skipped = 0;
        for (PppoeSubscription subscription : pppoeSubscriptionRepository
                .findByExpiryDateAndStatusAndTenantId(targetDueDate, PppoeSubscriptionStatus.ACTIVE, company.getId())) {
            InvokeOutcome outcome = generateForSubscription(subscription, targetDueDate);
            generated += outcome.generated();
            skipped += outcome.skipped();
        }
        log.info("[InvoiceScheduler] Done. company={} dueDate={} generated={} skipped={}",
                company.getCode(), targetDueDate, generated, skipped);
    }

    private InvokeOutcome generateForSubscription(PppoeSubscription subscription, LocalDate dueDate) {
        UUID subscriptionId = subscription.getId();
        if (subscriptionId == null || invoiceRepository.existsBySubscriptionIdAndDueDate(subscriptionId, dueDate)) {
            return new InvokeOutcome(0, 1);
        }
        PppoePackage pkg = subscription.getPackageId() != null
                ? pppoePackageRepository.findById(subscription.getPackageId()).orElse(null)
                : null;
        if (pkg == null || pkg.getPrice() == null) {
            log.info("[InvoiceScheduler] Skipping subscription {} — no billable package/price", subscriptionId);
            return new InvokeOutcome(0, 1);
        }
        String companyId = resolveCompany(subscription);
        if (companyId == null || companyId.isBlank()) {
            log.info("[InvoiceScheduler] Skipping subscription {} — no company context", subscriptionId);
            return new InvokeOutcome(0, 1);
        }
        Invoice invoice = Invoice.builder()
                .invoiceNumber(generateInvoiceNumber(companyId))
                .companyId(companyId)
                .customerId(subscription.getCustomerId())
                .customerIdxno(subscription.getCustomerIdxno())
                .subscriptionId(subscriptionId)
                .packageId(subscription.getPackageId())
                .packageName(pkg.getName())
                .amount(pkg.getPrice())
                .taxAmount(BigDecimal.ZERO)
                .status("UNPAID")
                .dueDate(dueDate)
                .createdByUsername("SYSTEM")
                .build();
        invoiceRepository.save(invoice);
        log.info("[InvoiceScheduler] Generated {} for subscription {} ({} {})",
                invoice.getInvoiceNumber(), subscriptionId, pkg.getName(), pkg.getPrice());
        return new InvokeOutcome(1, 0);
    }

    private String resolveCompany(PppoeSubscription subscription) {
        if (subscription.getAccount() != null
                && subscription.getAccount().getCompanyId() != null
                && !subscription.getAccount().getCompanyId().isBlank()) {
            return subscription.getAccount().getCompanyId();
        }
        if (subscription.getCustomerId() != null) {
            return customerRepository.findByCustomerId(subscription.getCustomerId())
                    .map(Customer::getCompanyId)
                    .filter(c -> c != null && !c.isBlank())
                    .orElse(null);
        }
        return null;
    }

    private String generateInvoiceNumber(String companyId) {
        String year = String.valueOf(BusinessTime.nowEat().getYear());
        int rnd = ThreadLocalRandom.current().nextInt(900000) + 100000;
        return "INV-" + companyId + "-" + year + "-" + rnd;
    }

    private record InvokeOutcome(int generated, int skipped) {
    }
}