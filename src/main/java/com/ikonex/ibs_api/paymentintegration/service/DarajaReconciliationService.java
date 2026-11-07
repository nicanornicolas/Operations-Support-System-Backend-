package com.ikonex.ibs_api.paymentintegration.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentGatewayEvent;
import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentIntent;
import com.ikonex.ibs_api.domain.reconciliation.repository.PaymentGatewayEventRepository;
import com.ikonex.ibs_api.domain.reconciliation.repository.PaymentIntentRepository;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.paymentintegration.config.MpesaConfig;
import com.ikonex.ibs_api.paymentintegration.dto.ReconciliationEntryDto;
import com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry;
import com.ikonex.ibs_api.paymentintegration.entity.MpesaTransactionStatusAudit;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.MpesaReconciliationEntryRepository;
import com.ikonex.ibs_api.paymentintegration.repository.MpesaTransactionStatusAuditRepository;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class DarajaReconciliationService {
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");
    private static final DateTimeFormatter DARAJA_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** At most this many pages of one statement per pull (a safety stop, far above a day's lines). */
    private static final int MAX_PULL_PAGES = 50;

    private final MpesaService mpesaService;
    private final MpesaConfig mpesaConfig;
    private final WebClient.Builder webClientBuilder;
    private final ObjectMapper objectMapper;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final TriggerPaymentRepository triggerPaymentRepository;
    private final CompanyRepository companyRepository;
    private final PaymentAccountRepository paymentAccountRepository;
    private final MpesaTransactionStatusAuditRepository auditRepository;
    private final MpesaReconciliationEntryRepository reconciliationRepository;
    private final PaymentIntentRepository paymentIntentRepository;
    private final PaymentGatewayEventRepository paymentGatewayEventRepository;
    private final DarajaAutoHealService darajaAutoHealService;
    private final CustomerRepository customerRepository;
    private final CustomerUserRepository customerUserRepository;
    private final NetPackageRepository netPackageRepository;
    private final AccountingService accountingService;
    private final AccountPostingRepository postingRepository;

    /** Optional so the unit tests that build this service by hand need not supply it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.domain.company.service.PaymentShortCodeDirectory shortCodes;

    /** Renews PPPoE accounts paid by account number; optional and lazy (tests, no cycle). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.ikonex.ibs_api.customer.service.PaymentService paymentService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PaybillTransactionRegister register;

    // Per-window customer-name caches — cleared at the start of each sweep so we
    // NEVER issue one Customer lookup per reconciliation row (N+1 avoidance).
    private final Map<String, String> customerNameByPhone = new HashMap<>();
    private final Map<UUID, String> customerNameByUuid = new HashMap<>();
    private final Map<Long, String> customerNameByIdxno = new HashMap<>();

    @CircuitBreaker(name = "darajaPull", fallbackMethod = "pullTransactionsFallback")
    @Retry(name = "darajaCall")
    public List<DarajaTransaction> pullTransactionsForWindow(LocalDateTime from, LocalDateTime to) {
        return pullTransactionsForWindow(from, to, null);
    }

    /** @param onlyCompany pull this company's short code only; null pulls every active company's */
    List<DarajaTransaction> pullTransactionsForWindow(LocalDateTime from, LocalDateTime to, String onlyCompany) {
        List<DarajaTransaction> allTransactions = new ArrayList<>();

        List<Company> activeCompanies = companyRepository.findByIsActiveTrue();
        for (Company company : activeCompanies) {
            if (onlyCompany != null && !sameCompany(onlyCompany, company.getCode())) {
                continue;
            }
            Optional<PaymentAccount> paybillAccount = paymentAccountRepository
                    .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                            company.getCode(), PaymentAccountType.PAYBILL);

            if (paybillAccount.isPresent()) {
                String shortCode = paybillAccount.get().getShortCode();
                List<DarajaTransaction> companyTransactions = pullTransactionsForCompany(company.getCode(), shortCode, from, to);
                allTransactions.addAll(companyTransactions);
            } else {
                log.warn("[Daraja Pull] No default PAYBILL account for company {}; skipping reconciliation for this company", company.getCode());
            }
        }

        return allTransactions;
    }

    private List<DarajaTransaction> pullTransactionsForCompany(String companyCode, String shortCode, LocalDateTime from, LocalDateTime to) {
        try {
            // The statement comes in pages of up to 100 lines. Safaricom's answer numbers them
            // (CurrentPage, TotalPages, HasNext; seen 7 Nov 2026) and OffSetValue asks for the
            // next page by its number. An answer without page numbers is followed by line count,
            // and a page that brings nothing new ends it, so this never loops for ever.
            String token = mpesaService.getAccessTokenForCompany(companyCode);
            Map<String, DarajaTransaction> byReceipt = new java.util.LinkedHashMap<>();
            String offset = "0";
            for (int page = 0; page < MAX_PULL_PAGES; page++) {
                String rawPayload = webClientBuilder.build()
                        .post()
                        .uri(mpesaConfig.getPullTransactionsUrl())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(Map.of(
                                "ShortCode", shortCode,
                                "StartDate", from.format(DARAJA_DATE_TIME),
                                "EndDate", to.format(DARAJA_DATE_TIME),
                                // Safaricom's Pull Transactions validator rejects missing/absent
                                // pagination as "OffSetValue is not a number"; it must be sent as
                                // a numeric string under the exact key OffSetValue (NOT "OffSet").
                                "OffSetValue", offset
                        ))
                        .retrieve()
                        .bodyToMono(String.class)
                        .block();
                auditRepository.save(MpesaTransactionStatusAudit.builder()
                        .statusSource("PULL_TRANSACTIONS")
                        .rawPayload(rawPayload == null ? "{}" : rawPayload)
                        .build());
                int before = byReceipt.size();
                for (DarajaTransaction transaction : parseTransactions(companyCode, rawPayload)) {
                    byReceipt.putIfAbsent(transaction.receiptNo(), transaction);
                }
                if (byReceipt.size() == before) {
                    break;
                }
                PullPage next = nextPage(rawPayload, byReceipt.size());
                if (next.last()) {
                    break;
                }
                offset = next.offset();
            }
            List<DarajaTransaction> transactions = List.copyOf(byReceipt.values());
            recordInRegister(shortCode, transactions);
            return transactions;
        } catch (WebClientResponseException.BadRequest ex) {
            // Safaricom rejects the pull (e.g. test shortcode not enabled for Transaction Pull).
            // Log the exact body and degrade gracefully so the reconciliation sweep returns a
            // clean 200 OK summary instead of an unhandled 500.
            String safaricomError = ex.getResponseBodyAsString();
            log.warn("[Daraja Pull] Safaricom 400 Bad Request: {}. Shortcode {} may not be enabled for Pull.",
                    safaricomError, shortCode);
            return List.of();
        } catch (Exception ex) {
            log.error("[Daraja Pull] Sweep call failed: {}", ex.getMessage(), ex);
            return List.of();
        }
    }

    public List<DarajaTransaction> pullTransactionsFallback(LocalDateTime from, LocalDateTime to, Throwable throwable) {
        throw new ReconciliationException("Daraja PullTransactions circuit breaker fallback", throwable);
    }

    /**
     * REQUIRES_NEW, deliberately. The scheduler method is @Transactional and calls this
     * twice per run (yesterday, then today); with default REQUIRED both windows joined
     * the scheduler's transaction, so a failure on the second one rolled back the first.
     * Each day is a self-contained unit of reconciliation and must commit on its own
     * merits. The scheduler's outer transaction keeps only pg_try_advisory_xact_lock,
     * which is the correct scope for a distributed lock -- a suspended outer transaction
     * still holds its xact lock, so cross-instance mutual exclusion is preserved.
     *
     * Callers must reach this through the injected bean, not `this`: Spring AOP proxies
     * are bypassed by self-invocation and the propagation would be silently ignored.
     *
     * Operational note: REQUIRES_NEW borrows a second connection while the outer
     * transaction holds the first, so the pool must have at least two.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ReconciliationSummary reconcileWindow(LocalDate day) {
        return reconcileWindow(day, null);
    }

    /**
     * One company's day: only its short code is pulled and only its own payments are
     * compared and reported. The scheduled sweep and the dashboard trigger call this once
     * per company, each inside that company's binding, so one company's slow or failing
     * Safaricom call never delays or mixes with another's.
     *
     * @param onlyCompany company code; null reconciles every company in one pass (older
     *                    callers and tests)
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ReconciliationSummary reconcileWindow(LocalDate day, String onlyCompany) {
        LocalDateTime start = day.atStartOfDay(EAT_ZONE).toLocalDateTime();
        LocalDateTime end = day.plusDays(1).atStartOfDay(EAT_ZONE).toLocalDateTime();
        List<DarajaTransaction> darajaTransactions = onlyCompany == null
                ? pullTransactionsForWindow(start, end)
                : pullTransactionsForWindow(start, end, onlyCompany);
        Set<String> darajaReceipts = new HashSet<>();
        int matched = 0;
        int unmatchedInIbs = 0;
        int ambiguous = 0;
        int autoHealed = 0;

        // Fresh per-window caches so a re-sweep never serves stale names/photos.
        customerNameByPhone.clear();
        customerNameByUuid.clear();
        customerNameByIdxno.clear();

        // Company code -> companies.id. PaymentIntent stores the tenant as a UUID while the
        // reconciliation entry and the payment rows store the CODE, so every comparison below
        // needs this bridge.
        Map<String, UUID> companyUuidByCode = companyRepository.findByIsActiveTrue().stream()
                .collect(Collectors.toMap(Company::getCode, Company::getId, (a, b) -> a));

        // Companies whose Pull shortcode is actually registered. Only these may emit
        // UNMATCHED_IN_DARAJA: for an unregistered shortcode Safaricom returns nothing, so
        // every settled payment would otherwise be flagged as a false mismatch -- exactly the
        // failure that made the ledger report one real-looking problem per payment.
        Set<String> pullRegisteredCompanies = pullRegisteredCompanyCodes();

        // Batch-resolve heal candidates once (2 set-based queries) instead of
        // querying per unmatched transaction inside the loop.
        Set<String> allCheckouts = darajaTransactions.stream()
                .map(DarajaTransaction::checkoutRequestId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<String> allReceipts = darajaTransactions.stream()
                .map(DarajaTransaction::receiptNo)
                .collect(Collectors.toSet());
        Map<String, PaymentIntent> intentsByCheckout = allCheckouts.isEmpty()
                ? Map.of()
                : paymentIntentRepository.findByCheckoutRequestIdIn(allCheckouts).stream()
                        .collect(Collectors.toMap(PaymentIntent::getCheckoutRequestId, java.util.function.Function.identity(), (a, b) -> a));
        Set<String> eventReceipts = allReceipts.isEmpty()
                ? Set.of()
                : paymentGatewayEventRepository.findByReceiptNumberIn(allReceipts).stream()
                        .map(PaymentGatewayEvent::getReceiptNumber)
                        .collect(Collectors.toSet());
        // PPPoE owners, batch-resolved. pppoe_payments has no company column and its
        // relations are LAZY, so this is read straight from the tenant_id the tenancy
        // migrations already populate rather than re-derived per row through the entity.
        Map<String, UUID> pppoeTenantByReceipt = allReceipts.isEmpty()
                ? Map.of()
                : pppoePaymentRepository.findTenantIdsByReceiptsIn(allReceipts).stream()
                        .filter(row -> row[0] != null)
                        .collect(Collectors.toMap(
                                row -> String.valueOf(row[0]),
                                row -> row[1] == null ? null : (UUID) row[1],
                                (a, b) -> a));

        // A paybill shared by several companies has one Safaricom statement listing all their
        // payments, pulled once per sharing company. Each receipt is reconciled by the company
        // whose payment it is; one nobody holds, by the first company of the group (so it is
        // reported once, not once per company). Receipts of system fee payments made into a
        // company's paybill are the platform's, not the company's sales, and are left out.
        Map<String, List<String>> sharedGroups = shortCodes == null ? Map.of() : shortCodes.sharedPaybillGroups();
        Map<String, String> receiptOwners = shortCodes == null ? Map.of() : shortCodes.ownersOfReceipts(allReceipts);
        Set<String> seenSharedReceipts = new HashSet<>();

        for (DarajaTransaction pulled : darajaTransactions) {
            DarajaTransaction transaction = pulled;
            String receiptNo = transaction.receiptNo();
            darajaReceipts.add(receiptNo);
            String receiptOwner = receiptOwners.get(receiptNo);
            if (com.ikonex.ibs_api.domain.company.service.PaymentShortCodeDirectory.PLATFORM_FEE.equals(receiptOwner)) {
                if (register != null) {
                    register.outcome(receiptNo, PaybillTransactionRegister.PLATFORM_FEE, null, null);
                }
                continue;
            }
            List<String> sharedWith = transaction.companyCode() == null ? null
                    : sharedGroups.get(transaction.companyCode().trim().toUpperCase(java.util.Locale.ROOT));
            if (sharedWith != null) {
                if (!seenSharedReceipts.add(receiptNo)) {
                    continue;                       // the same statement line, pulled for another sharing company
                }
                String reconciledBy = receiptOwner != null ? receiptOwner : sharedWith.get(0);
                if (!reconciledBy.equalsIgnoreCase(transaction.companyCode().trim())) {
                    if (onlyCompany != null) {
                        continue;                   // that company's own run reconciles it
                    }
                    transaction = transaction.withCompany(reconciledBy);
                }
            }
            // Tenant isolation: a transaction pulled for company X may only be matched
            // against company X's payments. Redundant with M-Pesa's globally unique
            // receipts, which is precisely why it is worth enforcing explicitly rather
            // than inheriting.
            String companyCode = transaction.companyCode();
            UUID companyUuid = companyUuidByCode.get(companyCode);
            if (companyUuid == null && companyCode != null) {
                companyUuid = companyUuidByCode.entrySet().stream()
                        .filter(e -> e.getKey().equalsIgnoreCase(companyCode.trim()))
                        .map(Map.Entry::getValue).findFirst().orElse(null);
            }
            UUID pppoeTenant = pppoeTenantByReceipt.get(receiptNo);
            // Tenant isolation for PPPoE: the payment must belong to the same company the
            // transaction was pulled for. An unresolved tenant does NOT fall back to global
            // matching -- it is an absence of data, not a finding, and matching it globally
            // would fail open. It is counted and reported instead.
            PppoePayment pppoePayment = companyUuid != null && companyUuid.equals(pppoeTenant)
                    ? pppoePaymentRepository.findByMpesaReceipt(receiptNo).orElse(null)
                    : null;
            TriggerPayment hotspotPayment = triggerPaymentRepository.findByMpesaReceipt(receiptNo)
                    .filter(p -> sameCompany(companyCode, p.getCompanyId()))
                    .orElse(null);
            String outcome;
            boolean resolved;
            String notes;
            String phone = null;
            String customerName = null;
            String serviceType = null;
            com.ikonex.ibs_api.customer.service.PaymentService.AccountNumberOutcome settled = null;
            if (pppoePayment != null && hotspotPayment != null) {
                outcome = "AMBIGUOUS";
                resolved = false;
                notes = "Receipt exists in both PPPoE and hotspot payment tables";
                phone = pppoePayment.getPhoneNumber();
                customerName = resolvePppoeCustomerName(pppoePayment);
                serviceType = "PPPOE";
                ambiguous++;
            } else if (pppoePayment != null) {
                outcome = "MATCHED";
                resolved = true;
                notes = "Auto-matched on receipt number";
                phone = pppoePayment.getPhoneNumber();
                customerName = resolvePppoeCustomerName(pppoePayment);
                serviceType = "PPPOE";
                matched++;
            } else if (hotspotPayment != null) {
                outcome = "MATCHED";
                resolved = true;
                notes = "Auto-matched on receipt number";
                phone = hotspotPayment.getCustomerNumber();
                customerName = resolveHotspotCustomerName(phone);
                serviceType = "HOTSPOT";
                matched++;
            } else if ((settled = settleByAccountNumber(transaction))
                    == com.ikonex.ibs_api.customer.service.PaymentService.AccountNumberOutcome.RENEWED) {
                outcome = "AUTO_RENEWED";
                resolved = true;
                notes = "Paybill payment to PPPoE account number " + transaction.billReference() + ": renewed automatically";
                phone = transaction.phoneNumber() != null ? transaction.phoneNumber() : transaction.msisdn();
                serviceType = "PPPOE";
                autoHealed++;
            } else if (healUnmatched(transaction, intentsByCheckout, eventReceipts, companyUuid)) {
                outcome = "AUTO_HEALED";
                resolved = true;
                notes = "Auto-healed via Daraja Pull API (orphaned PaymentIntent settled)";
                PaymentIntent intent = intentFor(transaction, intentsByCheckout, companyUuid);
                phone = intent != null ? intent.getPhoneNumber() : transaction.phoneNumber();
                serviceType = intent != null ? serviceTypeOf(intent) : null;
                autoHealed++;
            } else {
                outcome = "UNMATCHED_IN_IBS";
                resolved = false;
                notes = "Auto-heal skipped: no matching PaymentIntent or duplicate receipt. Manual review required."
                        + (sharedWith != null ? " The paybill is shared by " + String.join(", ", sharedWith)
                        + " and none of their records holds this receipt." : "");
                PaymentIntent intent = intentFor(transaction, intentsByCheckout, companyUuid);
                phone = intent != null ? intent.getPhoneNumber() : null;
                serviceType = intent != null ? serviceTypeOf(intent) : null;
                unmatchedInIbs++;
            }
            upsertEntry(day, companyCode, receiptNo, transaction.checkoutRequestId(), transaction.amount(),
                    transaction.transactionDate(), true, pppoePayment != null, hotspotPayment != null,
                    outcome, resolved, notes, phone, customerName, serviceType);
            registerOutcome(transaction, outcome, companyUuid, sharedWith != null, settled);
        }

        // Only payments whose company has a REGISTERED Pull shortcode are eligible to be
        // reported as UNMATCHED_IN_DARAJA. For an unregistered shortcode Safaricom's Pull
        // endpoint returns nothing at all, so "in IBS but not in Daraja" carries no
        // information -- it is a certainty, not a finding, and reporting it turns the screen
        // into one phantom problem per settled payment. The count is still reported so the
        // scope of what is not yet cross-checked stays visible.
        int unmatchedInDaraja = 0;
        int eligibleIbsPayments = 0;
        int notPullRegistered = 0;
        int companyUnresolved = 0;

        List<PppoePayment> pppoeWindow =
                pppoePaymentRepository.findByStatusAndCreatedAtBetween(PppoePaymentStatus.COMPLETED, start, end);
        // One join for the whole window instead of walking each payment's LAZY account /
        // subscription relations. A payment whose tenant_id does not resolve is absent here
        // and is counted as unattributable rather than being attributed to a guess.
        Map<UUID, String> pppoeCompanyById = pppoeWindow.isEmpty()
                ? Map.of()
                : pppoePaymentRepository.findCompanyCodesByIdIn(
                                pppoeWindow.stream().map(PppoePayment::getId).toList()).stream()
                        .filter(row -> row[0] != null && row[1] != null)
                        .collect(Collectors.toMap(row -> (UUID) row[0], row -> String.valueOf(row[1]), (a, b) -> a));

        for (var payment : pppoeWindow) {
            String pppoeCompany = pppoeCompanyById.get(payment.getId());
            if (onlyCompany != null && pppoeCompany != null && !sameCompany(onlyCompany, pppoeCompany)) {
                continue;   // another company's payment: reconciled in that company's own run
            }
            if (pppoeCompany == null) {
                companyUnresolved++;
                continue;
            }
            if (!pullRegisteredCompanies.contains(pppoeCompany)) {
                notPullRegistered++;
                continue;
            }
            eligibleIbsPayments++;
            if (payment.getMpesaReceipt() != null && !darajaReceipts.contains(payment.getMpesaReceipt())) {
                unmatchedInDaraja++;
                upsertEntry(day, pppoeCompany, payment.getMpesaReceipt(), payment.getCheckoutRequestId(), payment.getAmount(),
                        payment.getUpdatedAt(), false, true, false, "UNMATCHED_IN_DARAJA", false,
                        "Payment exists in IBS but not in Daraja PullTransactions. Requires manual audit.",
                        payment.getPhoneNumber(), resolvePppoeCustomerName(payment), "PPPOE");
            }
        }
        for (var payment : triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(start, end)) {
            if (onlyCompany != null && !sameCompany(onlyCompany, payment.getCompanyId())) {
                continue;   // another company's payment: reconciled in that company's own run
            }
            if (!pullRegisteredCompanies.contains(payment.getCompanyId())) {
                notPullRegistered++;
                continue;
            }
            eligibleIbsPayments++;
            if (payment.getMpesaReceipt() != null && !darajaReceipts.contains(payment.getMpesaReceipt())) {
                unmatchedInDaraja++;
                String phone = payment.getCustomerNumber();
                upsertEntry(day, payment.getCompanyId(), payment.getMpesaReceipt(), payment.getCheckoutRequestId(), payment.getAmount(),
                        payment.getUpdatedAt(), false, false, true, "UNMATCHED_IN_DARAJA", false,
                        "Payment exists in IBS but not in Daraja PullTransactions. Requires manual audit.",
                        phone, resolveHotspotCustomerName(phone), "HOTSPOT");
            }
        }

        if (companyUnresolved > 0) {
            log.warn("[Daraja] {} PPPoE payment(s) in {} have no resolvable tenant_id, so their owning "
                            + "company is unknown. They are NOT matched globally and NOT reported as "
                            + "mismatches: an absent tenant is missing data, not a finding. Attribute them "
                            + "then re-sweep this day.", companyUnresolved, day);
        }
        if (notPullRegistered > 0) {
            log.warn("[Daraja] Skipped {} settled payment(s) in {} whose company has no registered "
                            + "Pull shortcode; they cannot be cross-checked and are not reported as mismatches.",
                    notPullRegistered, day);
        }

        ReconciliationSummary summary = new ReconciliationSummary(day, darajaTransactions.size(),
                eligibleIbsPayments, matched, unmatchedInIbs, unmatchedInDaraja, ambiguous, autoHealed);
        log.info("Reconciliation for date {} company {} SUMMARY: {}", day, onlyCompany == null ? "ALL" : onlyCompany, summary);
        return summary;
    }

    /** Companies whose default PAYBILL account is registered for Daraja Transaction Pull. */
    private Set<String> pullRegisteredCompanyCodes() {
        Set<String> registered = paymentAccountRepository.findByIsActiveTrue().stream()
                .filter(account -> account.getCompany() != null)
                .filter(account -> DarajaPullRegistrationService.STATUS_REGISTERED
                        .equals(account.getPullRegistrationStatus())
                        || DarajaPullRegistrationService.STATUS_ALREADY_REGISTERED
                        .equals(account.getPullRegistrationStatus()))
                .map(account -> account.getCompany().getCode())
                .collect(Collectors.toSet());
        if (registered.isEmpty()) {
            log.info("[Daraja] No payment account is registered for Transaction Pull; the sweep will "
                    + "report TOTAL DARAJA=0 and suppress UNMATCHED_IN_DARAJA for every company. "
                    + "Register a shortcode via POST /api/v1/payments/mpesa/pull/register/{paymentAccountId}.");
        }
        return registered;
    }

    /** The PaymentIntent for this transaction, but only when it belongs to the same company. */
    private PaymentIntent intentFor(DarajaTransaction transaction,
                                    Map<String, PaymentIntent> intentsByCheckout,
                                    UUID companyUuid) {
        String checkoutRequestId = transaction.checkoutRequestId();
        if (checkoutRequestId == null || checkoutRequestId.isBlank()) {
            return null;
        }
        PaymentIntent intent = intentsByCheckout.get(checkoutRequestId);
        if (intent == null) {
            return null;
        }
        return companyUuid == null || companyUuid.equals(intent.getCompanyId()) ? intent : null;
    }

    /** Company codes, compared case-insensitively, tolerating a missing side. */
    private boolean sameCompany(String a, String b) {
        if (a == null || a.isBlank()) {
            // The transaction has no attributable company (unknown tenant). Fall back to the
            // previous global behaviour rather than silently discarding real matches.
            return true;
        }
        return b != null && a.trim().equalsIgnoreCase(b.trim());
    }

    private boolean healUnmatched(DarajaTransaction transaction,
                                  Map<String, PaymentIntent> intentsByCheckout,
                                  Set<String> eventReceipts,
                                  UUID companyUuid) {
        String checkoutRequestId = transaction.checkoutRequestId();
        // Tenant isolation: never auto-heal an intent that belongs to another company.
        if (checkoutRequestId == null || checkoutRequestId.isBlank()
                || intentFor(transaction, intentsByCheckout, companyUuid) == null) {
            return false;
        }
        if (eventReceipts.contains(transaction.receiptNo())) {
            // Already settled by a prior sweep (or a webhook event): keep the
            // stable AUTO_HEALED outcome instead of flipping back to UNMATCHED_IN_IBS.
            log.info("Receipt {} already settled for checkoutRequestId {}; keeping AUTO_HEALED",
                    transaction.receiptNo(), checkoutRequestId);
            return true;
        }
        try {
            darajaAutoHealService.heal(
                    checkoutRequestId,
                    transaction.receiptNo(),
                    transaction.amount(),
                    transaction.phoneNumber() != null ? transaction.phoneNumber() : transaction.msisdn(),
                    transaction.transactionDate(),
                    transaction.rawPayload());
            log.info("Auto-healed PaymentIntent for checkoutRequestId {} via Daraja Pull receipt {}",
                    checkoutRequestId, transaction.receiptNo());
            return true;
        } catch (Exception ex) {
            log.error("Auto-heal failed for checkoutRequestId {} receipt {}",
                    checkoutRequestId, transaction.receiptNo(), ex);
            return false;
        }
    }

    @CircuitBreaker(name = "darajaQuery", fallbackMethod = "queryStatusFallback")
    @Retry(name = "darajaCall")
    public MpesaStatusResponse queryTransactionStatus(String checkoutRequestId, String receiptNo) {
        try {
            String rawPayload = webClientBuilder.build()
                    .post()
                    .uri(mpesaConfig.getQueryTransactionStatusUrl())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + mpesaService.getAccessTokenForTransaction(checkoutRequestId, receiptNo))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of(
                            "CheckoutRequestID", checkoutRequestId == null ? "" : checkoutRequestId,
                            "ReceiptNo", receiptNo == null ? "" : receiptNo
                    ))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            auditRepository.save(MpesaTransactionStatusAudit.builder()
                    .receiptNo(receiptNo)
                    .checkoutRequestId(checkoutRequestId)
                    .statusSource("QUERY_STATUS")
                    .rawPayload(rawPayload == null ? "{}" : rawPayload)
                    .build());
            JsonNode root = objectMapper.readTree(rawPayload == null ? "{}" : rawPayload);
            String resolvedReceipt = text(root, "MpesaReceiptNumber", receiptNo);
            BigDecimal amount = decimal(root, "Amount");
            return new MpesaStatusResponse(isCompleted(root), amount, resolvedReceipt, text(root, "TransactionDate", null), rawPayload);
        } catch (Exception ex) {
            throw new ReconciliationException("Daraja QueryTransactionStatus failed", ex);
        }
    }

    public MpesaStatusResponse queryStatusFallback(String checkoutRequestId, String receiptNo, Throwable throwable) {
        throw new ReconciliationException("Daraja QueryTransactionStatus circuit breaker fallback", throwable);
    }

    /**
     * The lines of a Pull reply. Safaricom documents
     * {@code {"ResponseCode":"1000","Response":[[{"transactionId","trxDate","msisdn","sender",
     * "transactiontype","billreference","amount","organizationname"}]]}} (a list of lists); the
     * older {@code Transactions} / {@code Result.Transactions} shape with {@code ReceiptNo} is
     * still read. "No records" (1001) has neither and gives no lines.
     */
    List<DarajaTransaction> parseTransactions(String companyCode, String rawPayload) throws Exception {
        JsonNode root = objectMapper.readTree(rawPayload == null || rawPayload.isBlank() ? "{}" : rawPayload);
        List<JsonNode> lines = new ArrayList<>();
        for (JsonNode list : List.of(root.path("Transactions"), root.path("Result").path("Transactions"), root.path("Response"))) {
            collectLines(list, lines);
        }
        List<DarajaTransaction> results = new ArrayList<>();
        for (JsonNode node : lines) {
            results.add(new DarajaTransaction(
                    companyCode,
                    text(node, "ReceiptNo", text(node, "MpesaReceiptNumber", text(node, "transactionId", null))),
                    text(node, "CheckoutRequestID", null),
                    amountOf(text(node, "Amount", text(node, "amount", null))),
                    PaybillTransactionRegister.parseTime(text(node, "TransactionDate", text(node, "trxDate", null))),
                    text(node, "PhoneNumber", null),
                    text(node, "MSISDN", text(node, "msisdn", null)),
                    node.toString(),
                    // the paybill "Account Number"; Safaricom's field name differs between APIs
                    text(node, "BillRefNumber", text(node, "billreference", text(node, "BillReference",
                            text(node, "AccountReference", null))))
            ));
        }
        return results.stream().filter(t -> t.receiptNo() != null && t.amount() != null).toList();
    }

    /** What to ask for after this page: the next page's number, or none. */
    record PullPage(boolean last, String offset) {
    }

    PullPage nextPage(String rawPayload, int linesSoFar) {
        try {
            JsonNode root = objectMapper.readTree(rawPayload == null || rawPayload.isBlank() ? "{}" : rawPayload);
            JsonNode hasNext = root.path("HasNext");
            if (!hasNext.isMissingNode() && !hasNext.isNull()) {
                if (!hasNext.asBoolean(false)) {
                    return new PullPage(true, null);
                }
                return new PullPage(false, String.valueOf(root.path("CurrentPage").asInt(0) + 1));
            }
        } catch (Exception ignored) {
            // an answer we cannot read has no next page we could ask for
            return new PullPage(true, null);
        }
        return new PullPage(false, String.valueOf(linesSoFar));
    }

    /** The line objects of a list, looking one level into nested lists ({@code [[{...}]]}). */
    private static void collectLines(JsonNode list, List<JsonNode> into) {
        if (list == null || !list.isArray()) {
            return;
        }
        for (JsonNode item : list) {
            if (item.isObject()) {
                into.add(item);
            } else if (item.isArray()) {
                item.forEach(inner -> {
                    if (inner.isObject()) {
                        into.add(inner);
                    }
                });
            }
        }
    }

    private static BigDecimal amountOf(String value) {
        try {
            return value == null ? null : new BigDecimal(value.trim().replace(",", ""));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** Each pulled line goes into the paybill register (what became of it is set by the reconciliation). */
    private void recordInRegister(String shortCode, List<DarajaTransaction> transactions) {
        if (register == null) {
            return;
        }
        for (DarajaTransaction t : transactions) {
            register.record(new PaybillTransactionRegister.Line(t.receiptNo(), shortCode, t.amount(), t.billReference(),
                    com.ikonex.ibs_api.customer.service.PppoeAccountNumbers.normalize(t.billReference()),
                    t.msisdn() != null ? t.msisdn() : t.phoneNumber(), null, t.transactionDate(),
                    PaybillTransactionRegister.SOURCE_PULL, t.rawPayload()));
        }
    }

    /**
     * Writes what the reconciliation made of a pulled line into the register. A line left for
     * review on a shared paybill whose account was not found belongs to no company (system
     * administrators only); on a company's own paybill, to that company.
     */
    private void registerOutcome(DarajaTransaction transaction, String reconciliation, UUID companyUuid,
                                 boolean sharedPaybill,
                                 com.ikonex.ibs_api.customer.service.PaymentService.AccountNumberOutcome settled) {
        if (register == null) {
            return;
        }
        String outcome;
        String reason = null;
        UUID tenant = companyUuid;
        switch (reconciliation) {
            case "AUTO_RENEWED" -> outcome = PaybillTransactionRegister.RENEWED;
            case "MATCHED", "AMBIGUOUS", "AUTO_HEALED" -> outcome = PaybillTransactionRegister.RECORDED;
            default -> {
                if (PaybillTransactionRegister.isPromptReference(transaction.billReference())) {
                    return;     // a prompt IBS sent: settled by its callback; PaybillPromptMatcher decides
                }
                outcome = PaybillTransactionRegister.NEEDS_REVIEW;
                boolean accountFound = settled == com.ikonex.ibs_api.customer.service.PaymentService.AccountNumberOutcome.NO_PACKAGE
                        || settled == com.ikonex.ibs_api.customer.service.PaymentService.AccountNumberOutcome.UNDERPAID;
                if (accountFound) {
                    reason = PaybillTransactionRegister.reasonOf(settled);
                } else {
                    reason = transaction.billReference() == null || transaction.billReference().isBlank()
                            ? PaybillTransactionRegister.REASON_NO_ACCOUNT_NUMBER
                            : PaybillTransactionRegister.REASON_UNKNOWN_ACCOUNT;
                    if (sharedPaybill) {
                        tenant = null;
                    }
                }
            }
        }
        register.outcome(transaction.receiptNo(), outcome, reason, tenant);
    }

    /**
     * A paybill payment with a PPPoE account number as its "Account Number" renews that account,
     * as a paid prompt would. Only accounts of the company this window runs for are found (row
     * security). A failure is logged and the line stays for manual review.
     */
    private com.ikonex.ibs_api.customer.service.PaymentService.AccountNumberOutcome settleByAccountNumber(
            DarajaTransaction transaction) {
        if (paymentService == null || transaction.billReference() == null || transaction.billReference().isBlank()
                || PaybillTransactionRegister.isPromptReference(transaction.billReference())) {
            return null;
        }
        try {
            return paymentService.settleByAccountNumber(transaction.billReference(), transaction.receiptNo(),
                    transaction.amount(), transaction.phoneNumber() != null ? transaction.phoneNumber() : transaction.msisdn(),
                    "M-Pesa Paybill");
        } catch (RuntimeException ex) {
            log.warn("[Daraja] Paybill payment {} to account {} not renewed automatically: {}",
                    transaction.receiptNo(), transaction.billReference(), ex.getMessage());
            return null;
        }
    }

    private void upsertEntry(LocalDate day, String companyCode, String receiptNo, String checkoutRequestId,
                             BigDecimal amount, LocalDateTime transactionDate, boolean safaricomExists,
                             boolean pppoeExists, boolean hotspotExists, String outcome, boolean resolved,
                             String notes, String phoneNumber, String customerName, String serviceType) {
        MpesaReconciliationEntry entry = reconciliationRepository.findByReconciliationDateAndReceiptNo(day, receiptNo)
                .orElseGet(MpesaReconciliationEntry::new);
        entry.setReconciliationDate(day);
        entry.setReceiptNo(receiptNo);
        // Only ever overwritten when known, so a historical entry with no attributable
        // company is not nulled out by a later sweep.
        if (companyCode != null && !companyCode.isBlank()) {
            entry.setCompanyId(companyCode);
        }
        entry.setCheckoutRequestId(checkoutRequestId);
        entry.setPhoneNumber(phoneNumber);
        entry.setCustomerName(customerName);
        entry.setServiceType(serviceType);
        entry.setAmount(amount == null ? BigDecimal.ZERO : amount);
        entry.setTransactionDate(transactionDate);
        entry.setSafaricomExists(safaricomExists);
        entry.setPppoeExists(pppoeExists);
        entry.setHotspotExists(hotspotExists);
        entry.setOutcome(outcome);
        entry.setResolved(resolved);
        entry.setResolutionNotes(notes);
        reconciliationRepository.save(entry);
    }

    /**
     * A6 — Force-post a skipped/GL-pending receipt to the dimensional ledger.
     * Returns the updated entry DTO + a fresh outcome summary so the view can
     * refresh its chips in the same round-trip. Idempotent: re-posting a receipt
     * that already has a 1110 row (under ANY callback source type) is a no-op.
     */
    @Transactional
    public Map<String, Object> forcePostReceipt(LocalDate day, String receiptNo, String actor) {
        MpesaReconciliationEntry entry = reconciliationRepository.findByReconciliationDateAndReceiptNo(day, receiptNo)
                .orElseThrow(() -> new ApiException(
                        "No reconciliation entry for receipt " + receiptNo + " on " + day, HttpStatus.NOT_FOUND));

        TriggerPayment hotspot = triggerPaymentRepository.findByMpesaReceipt(receiptNo).orElse(null);
        PppoePayment pppoe = pppoePaymentRepository.findByMpesaReceipt(receiptNo).orElse(null);

        if (hotspot != null && pppoe != null) {
            throw new ApiException(
                    "Receipt " + receiptNo + " exists in BOTH hotspot and PPPoE tables — refusing to guess which side is truth",
                    HttpStatus.UNPROCESSABLE_ENTITY);
        }
        UUID paymentId = hotspot != null ? hotspot.getId() : (pppoe != null ? pppoe.getId() : null);
        if (paymentId == null) {
            throw new ApiException("No payment found for receipt " + receiptNo, HttpStatus.NOT_FOUND);
        }

        if (!postToLedger(hotspot, pppoe, receiptNo)) {
            log.info("[FORCE-POST] Receipt {} already exists in the ledger — no-op", receiptNo);
            entry.setResolved(true);
            entry.setResolutionNotes("Already posted to the general ledger (no-op). " + entry.getResolutionNotes());
            reconciliationRepository.save(entry);
            return Map.of("entry", ReconciliationEntryDto.from(entry),
                    "summary", summaryCounts(day), "posted", false);
        }

        String actorName = (actor == null || actor.isBlank()) ? "USER" : actor;
        entry.setResolved(true);
        entry.setResolutionNotes("Force-posted to GL by " + actorName + " on " + BusinessTime.nowEat()
                + ". " + entry.getResolutionNotes());
        reconciliationRepository.save(entry);

        return Map.of("entry", ReconciliationEntryDto.from(entry),
                "summary", summaryCounts(day), "posted", true);
    }

    /**
     * Books a confirmed M-Pesa payment's revenue (Dr 1110 / Cr 4100 hotspot, 4200 PPPoE)
     * when the settlement never reached the ledger. Idempotent: returns false when a
     * 1110 row already exists under any callback source type.
     */
    private boolean postToLedger(TriggerPayment hotspot, PppoePayment pppoe, String label) {
        UUID paymentId = hotspot != null ? hotspot.getId() : pppoe.getId();
        boolean alreadyPosted =
                postingRepository.existsBySourceTypeAndSourceIdAndAccountCode("MPESA_HOTSPOT", paymentId, "1110")
                || postingRepository.existsBySourceTypeAndSourceIdAndAccountCode("MPESA_TV", paymentId, "1110")
                || postingRepository.existsBySourceTypeAndSourceIdAndAccountCode("MPESA_RECEIPT", paymentId, "1110")
                || postingRepository.existsBySourceTypeAndSourceIdAndAccountCode("MPESA_PPPOE", paymentId, "1110");
        if (alreadyPosted) {
            return false;
        }

        BigDecimal amount = hotspot != null ? hotspot.getAmount() : pppoe.getAmount();
        if ((amount == null || amount.signum() <= 0) && hotspot != null && hotspot.getPackageId() != null) {
            // Metadata-less STK-Query receipts have no stored amount; fall back to
            // the package price, exactly like TriggerPaymentService.triggerPayment.
            amount = netPackageRepository.findById(hotspot.getPackageId().longValue())
                    .map(NetPackage::getPrice)
                    .filter(Objects::nonNull)
                    .orElse(null);
        }
        if (amount == null || amount.signum() <= 0) {
            throw new ApiException("No amount available for " + label + " — cannot post to the ledger",
                    HttpStatus.UNPROCESSABLE_ENTITY);
        }

        if (hotspot != null) {
            accountingService.postPaymentSettlement(hotspot.getId(), "MPESA_HOTSPOT", amount,
                    hotspotDimensions(hotspot), "4100");
        } else {
            accountingService.postPaymentSettlement(pppoe.getId(), "MPESA_PPPOE", amount,
                    pppoeDimensions(pppoe), "4200");
        }
        log.info("[FORCE-POST] {} posted to GL (amount={}, sourceType={})", label, amount,
                hotspot != null ? "MPESA_HOTSPOT" : "MPESA_PPPOE");
        return true;
    }

    /**
     * Posts a confirmed payment to the ledger by payment id, for the reconciliation
     * "Needs attention" list: it does not depend on a Safaricom sweep entry, which
     * never exists while the Pull API is unregistered. Hotspot status PAID_GL_PENDING
     * moves to PAID_GL_POSTED once booked.
     *
     * @param requiredCompany caller's company scope; null = all companies (SYSADMIN)
     */
    @Transactional
    public Map<String, Object> postPaymentToLedger(UUID paymentId, String requiredCompany, String actor) {
        TriggerPayment hotspot = triggerPaymentRepository.findById(paymentId).orElse(null);
        PppoePayment pppoe = hotspot == null ? pppoePaymentRepository.findById(paymentId).orElse(null) : null;
        if (hotspot == null && pppoe == null) {
            throw new ApiException("Payment not found: " + paymentId, HttpStatus.NOT_FOUND);
        }
        if (hotspot != null) {
            if (!Boolean.TRUE.equals(hotspot.getIssuccessfull())) {
                throw new ApiException("Payment " + paymentId + " is not confirmed by M-Pesa", HttpStatus.CONFLICT);
            }
            if (requiredCompany != null && !requiredCompany.equals(hotspot.getCompanyId())) {
                throw new ApiException("This payment belongs to another company.", HttpStatus.FORBIDDEN);
            }
        } else if (requiredCompany != null) {
            // PPPoE payments carry no company column; only the all-companies scope may post them here.
            throw new ApiException("PPPoE payments can only be posted from the all-companies view.",
                    HttpStatus.FORBIDDEN);
        }

        String label = "payment " + paymentId;
        boolean posted = postToLedger(hotspot, pppoe, label);
        if (posted && hotspot != null && "PAID_GL_PENDING".equals(hotspot.getStatus())) {
            hotspot.setStatus("PAID_GL_POSTED");
            triggerPaymentRepository.save(hotspot);
        }
        log.info("[FORCE-POST] {} by {} — posted={}", label,
                (actor == null || actor.isBlank()) ? "USER" : actor, posted);
        return Map.of("paymentId", paymentId, "posted", posted,
                "message", posted ? "Revenue booked in the ledger." : "Already in the ledger — nothing to do.");
    }

    private Map<String, Long> summaryCounts(LocalDate day) {
        return reconciliationRepository.findByReconciliationDate(day).stream()
                .collect(Collectors.groupingBy(MpesaReconciliationEntry::getOutcome, Collectors.counting()));
    }

    private FinancialDimensions hotspotDimensions(TriggerPayment payment) {
        // R-03: no default-company fallback — a payment without company context
        // must not be postable to the GL.
        if (payment.getCompanyId() == null || payment.getCompanyId().isBlank()) {
            throw new ApiException("No company context for hotspot payment " + payment.getId(),
                    HttpStatus.BAD_REQUEST);
        }
        Long customerIdxno = null;
        String phone = payment.getCustomerNumber();
        if (phone != null && !phone.isBlank()) {
            try {
                customerIdxno = customerUserRepository.findByPhoneNumber(PhoneUtil.normalizePhone(phone))
                        .map(com.ikonex.ibs_api.customer.entity.CustomerUser::getIdxno)
                        .orElse(null);
            } catch (Exception ex) {
                log.warn("[FORCE-POST] Could not resolve customer idxno for {}: {}", phone, ex.getMessage());
            }
        }
        return FinancialDimensions.builder()
                .companyId(payment.getCompanyId())
                .stationId(payment.getStationId())
                .routerId(payment.getRouterId())
                .customerId(customerIdxno)
                .serviceType("HOTSPOT")
                .transactionId(payment.getId())
                .build();
    }

    private FinancialDimensions pppoeDimensions(PppoePayment payment) {
        var account = payment.getAccount();
        if (account == null || account.getCompanyId() == null || account.getCompanyId().isBlank()) {
            // R-03: fail closed — never force-post without a company context.
            throw new ApiException("No company context for PPPoE payment " + payment.getId(),
                    HttpStatus.BAD_REQUEST);
        }
        FinancialDimensions.FinancialDimensionsBuilder builder = FinancialDimensions.builder()
                .companyId(account.getCompanyId())
                .stationId(account.getStationId())
                .routerId(account.getNetworkDeviceId())
                .customerId(payment.getCustomerIdxno())
                .serviceType("PPPOE")
                .transactionId(payment.getId());
        if (payment.getSubscription() != null) {
            builder.pppoePackageId(payment.getSubscription().getPackageId());
        }
        return builder.build();
    }

    // ── Payer-profile enrichment (A5) ───────────────────────────────────────

    private String resolveHotspotCustomerName(String phone) {
        String name = customerNameForPhone(phone);
        return name != null ? name : "GUEST-HOTSPOT";
    }

    private String resolvePppoeCustomerName(PppoePayment payment) {
        String name = null;
        if (payment.getCustomerId() != null) {
            name = customerNameForUuid(payment.getCustomerId());
        }
        if (name == null && payment.getCustomerIdxno() != null) {
            name = customerNameForIdxno(payment.getCustomerIdxno());
        }
        return name != null ? name : "SUBSCRIBER";
    }

    private String customerNameForPhone(String phone) {
        if (phone == null || phone.isBlank()) return null;
        return customerNameByPhone.computeIfAbsent(phone, key ->
                findCustomerByAnyPhoneFormat(key).map(this::fullNameOf).orElse(null));
    }

    private String customerNameForUuid(UUID customerUuid) {
        if (customerUuid == null) return null;
        return customerNameByUuid.computeIfAbsent(customerUuid, id ->
                customerRepository.findByCustomerId(id).map(this::fullNameOf).orElse(null));
    }

    private String customerNameForIdxno(Long idxno) {
        if (idxno == null) return null;
        return customerNameByIdxno.computeIfAbsent(idxno, id ->
                customerRepository.findById(id).map(this::fullNameOf).orElse(null));
    }

    private Optional<Customer> findCustomerByAnyPhoneFormat(String phone) {
        String normalized = PhoneUtil.normalizePhone(phone);
        if (normalized != null) {
            Optional<Customer> byNormalized = customerRepository.findByPhoneNumber(normalized);
            if (byNormalized.isPresent()) return byNormalized;
        }
        return customerRepository.findByPhoneNumber(phone);
    }

    private String fullNameOf(Customer customer) {
        if (customer.getFullName() != null && !customer.getFullName().isBlank()) {
            return customer.getFullName();
        }
        return String.format("%s %s", String.valueOf(customer.getFirstname()), String.valueOf(customer.getLname()))
                .replace("null", "")
                .trim();
    }

    private String serviceTypeOf(PaymentIntent intent) {
        if (intent == null || intent.getServiceOrder() == null || intent.getServiceOrder().getServiceType() == null) {
            return null;
        }
        return intent.getServiceOrder().getServiceType().name();
    }

    private String text(JsonNode node, String field, String defaultValue) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() || value.asText().isBlank() ? defaultValue : value.asText();
    }

    private BigDecimal decimal(JsonNode node, String field) {
        String text = text(node, field, null);
        return text == null ? null : new BigDecimal(text);
    }

    private boolean isCompleted(JsonNode root) {
        String resultCode = text(root, "ResultCode", text(root, "ResponseCode", ""));
        return "0".equals(resultCode) || "COMPLETED".equalsIgnoreCase(text(root, "Status", ""));
    }

    /**
     * companyCode is the tenant this transaction was pulled FOR, stamped by
     * pullTransactionsForCompany. Without it, pullTransactionsForWindow flattens every
     * company's transactions into one list and reconcileWindow matches them globally --
     * correct today only because M-Pesa receipt numbers happen to be globally unique, which
     * is an external accident rather than a tenant-isolation control.
     */
    /** @param billReference the "Account Number" the payer typed on a paybill payment, when M-Pesa gives it */
    public record DarajaTransaction(String companyCode, String receiptNo, String checkoutRequestId,
                                    BigDecimal amount, LocalDateTime transactionDate, String phoneNumber,
                                    String msisdn, String rawPayload, String billReference) {

        public DarajaTransaction(String companyCode, String receiptNo, String checkoutRequestId,
                                 BigDecimal amount, LocalDateTime transactionDate, String phoneNumber,
                                 String msisdn, String rawPayload) {
            this(companyCode, receiptNo, checkoutRequestId, amount, transactionDate, phoneNumber, msisdn, rawPayload, null);
        }

        /** The same statement line, reconciled for another company (a shared paybill). */
        public DarajaTransaction withCompany(String company) {
            return new DarajaTransaction(company, receiptNo, checkoutRequestId, amount, transactionDate, phoneNumber,
                    msisdn, rawPayload, billReference);
        }
    }

    public record ReconciliationSummary(LocalDate day, int totalDaraja, int totalIbs, int matched,
                                        int unmatchedInIbs, int unmatchedInDaraja, int ambiguous,
                                        int autoHealedCount) {
    }

    public record MpesaStatusResponse(boolean completed, BigDecimal amount, String receiptNo,
                                      String transactionDate, String rawPayload) {
    }
}
