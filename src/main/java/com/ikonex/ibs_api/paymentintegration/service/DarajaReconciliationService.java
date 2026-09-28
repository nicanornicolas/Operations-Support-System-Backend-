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

    // Per-window customer-name caches — cleared at the start of each sweep so we
    // NEVER issue one Customer lookup per reconciliation row (N+1 avoidance).
    private final Map<String, String> customerNameByPhone = new HashMap<>();
    private final Map<UUID, String> customerNameByUuid = new HashMap<>();
    private final Map<Long, String> customerNameByIdxno = new HashMap<>();

    @CircuitBreaker(name = "darajaPull", fallbackMethod = "pullTransactionsFallback")
    @Retry(name = "darajaCall")
    public List<DarajaTransaction> pullTransactionsForWindow(LocalDateTime from, LocalDateTime to) {
        List<DarajaTransaction> allTransactions = new ArrayList<>();

        List<Company> activeCompanies = companyRepository.findByIsActiveTrue();
        for (Company company : activeCompanies) {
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
            String rawPayload = webClientBuilder.build()
                    .post()
                    .uri(mpesaConfig.getPullTransactionsUrl())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + mpesaService.getAccessTokenForCompany(companyCode))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of(
                            "ShortCode", shortCode,
                            "StartDate", from.format(DARAJA_DATE_TIME),
                            "EndDate", to.format(DARAJA_DATE_TIME),
                            // Safaricom's Pull Transactions validator rejects missing/absent
                            // pagination as "OffSetValue is not a number"; it must be sent as
                            // a numeric string under the exact key OffSetValue (NOT "OffSet").
                            "OffSetValue", "0"
                    ))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            auditRepository.save(MpesaTransactionStatusAudit.builder()
                    .statusSource("PULL_TRANSACTIONS")
                    .rawPayload(rawPayload == null ? "{}" : rawPayload)
                    .build());
            return parseTransactions(rawPayload);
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

    @Transactional
    public ReconciliationSummary reconcileWindow(LocalDate day) {
        LocalDateTime start = day.atStartOfDay(EAT_ZONE).toLocalDateTime();
        LocalDateTime end = day.plusDays(1).atStartOfDay(EAT_ZONE).toLocalDateTime();
        List<DarajaTransaction> darajaTransactions = pullTransactionsForWindow(start, end);
        Set<String> darajaReceipts = new HashSet<>();
        int matched = 0;
        int unmatchedInIbs = 0;
        int ambiguous = 0;
        int autoHealed = 0;

        // Fresh per-window caches so a re-sweep never serves stale names/photos.
        customerNameByPhone.clear();
        customerNameByUuid.clear();
        customerNameByIdxno.clear();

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

        for (DarajaTransaction transaction : darajaTransactions) {
            String receiptNo = transaction.receiptNo();
            darajaReceipts.add(receiptNo);
            PppoePayment pppoePayment = pppoePaymentRepository.findByMpesaReceipt(receiptNo).orElse(null);
            TriggerPayment hotspotPayment = triggerPaymentRepository.findByMpesaReceipt(receiptNo).orElse(null);
            String outcome;
            boolean resolved;
            String notes;
            String phone = null;
            String customerName = null;
            String serviceType = null;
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
            } else if (healUnmatched(transaction, intentsByCheckout, eventReceipts)) {
                outcome = "AUTO_HEALED";
                resolved = true;
                notes = "Auto-healed via Daraja Pull API (orphaned PaymentIntent settled)";
                PaymentIntent intent = intentsByCheckout.get(transaction.checkoutRequestId());
                phone = intent != null ? intent.getPhoneNumber() : transaction.phoneNumber();
                serviceType = intent != null ? serviceTypeOf(intent) : null;
                autoHealed++;
            } else {
                outcome = "UNMATCHED_IN_IBS";
                resolved = false;
                notes = "Auto-heal skipped: no matching PaymentIntent or duplicate receipt. Manual review required.";
                PaymentIntent intent = intentsByCheckout.get(transaction.checkoutRequestId());
                phone = intent != null ? intent.getPhoneNumber() : null;
                serviceType = intent != null ? serviceTypeOf(intent) : null;
                unmatchedInIbs++;
            }
            upsertEntry(day, receiptNo, transaction.checkoutRequestId(), transaction.amount(),
                    transaction.transactionDate(), true, pppoePayment != null, hotspotPayment != null,
                    outcome, resolved, notes, phone, customerName, serviceType);
        }

        int unmatchedInDaraja = 0;
        for (var payment : pppoePaymentRepository.findByStatusAndCreatedAtBetween(PppoePaymentStatus.COMPLETED, start, end)) {
            if (payment.getMpesaReceipt() != null && !darajaReceipts.contains(payment.getMpesaReceipt())) {
                unmatchedInDaraja++;
                upsertEntry(day, payment.getMpesaReceipt(), payment.getCheckoutRequestId(), payment.getAmount(),
                        payment.getUpdatedAt(), false, true, false, "UNMATCHED_IN_DARAJA", false,
                        "Payment exists in IBS but not in Daraja PullTransactions. Requires manual audit.",
                        payment.getPhoneNumber(), resolvePppoeCustomerName(payment), "PPPOE");
            }
        }
        for (var payment : triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(start, end)) {
            if (payment.getMpesaReceipt() != null && !darajaReceipts.contains(payment.getMpesaReceipt())) {
                unmatchedInDaraja++;
                String phone = payment.getCustomerNumber();
                upsertEntry(day, payment.getMpesaReceipt(), payment.getCheckoutRequestId(), payment.getAmount(),
                        payment.getUpdatedAt(), false, false, true, "UNMATCHED_IN_DARAJA", false,
                        "Payment exists in IBS but not in Daraja PullTransactions. Requires manual audit.",
                        phone, resolveHotspotCustomerName(phone), "HOTSPOT");
            }
        }

        ReconciliationSummary summary = new ReconciliationSummary(day, darajaTransactions.size(),
                pppoePaymentRepository.findByStatusAndCreatedAtBetween(PppoePaymentStatus.COMPLETED, start, end).size()
                        + triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(start, end).size(),
                matched, unmatchedInIbs, unmatchedInDaraja, ambiguous, autoHealed);
        log.info("Reconciliation for date {} SUMMARY: {}", day, summary);
        return summary;
    }

    private boolean healUnmatched(DarajaTransaction transaction,
                                  Map<String, PaymentIntent> intentsByCheckout,
                                  Set<String> eventReceipts) {
        String checkoutRequestId = transaction.checkoutRequestId();
        if (checkoutRequestId == null || checkoutRequestId.isBlank() || !intentsByCheckout.containsKey(checkoutRequestId)) {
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

    private List<DarajaTransaction> parseTransactions(String rawPayload) throws Exception {
        JsonNode root = objectMapper.readTree(rawPayload == null ? "{}" : rawPayload);
        JsonNode transactions = root.path("Transactions").isArray() ? root.path("Transactions") : root.path("Result").path("Transactions");
        List<DarajaTransaction> results = new ArrayList<>();
        if (transactions.isArray()) {
            for (JsonNode node : transactions) {
                results.add(new DarajaTransaction(
                        text(node, "ReceiptNo", text(node, "MpesaReceiptNumber", null)),
                        text(node, "CheckoutRequestID", null),
                        decimal(node, "Amount"),
                        parseDate(text(node, "TransactionDate", null)),
                        text(node, "PhoneNumber", null),
                        text(node, "MSISDN", null),
                        node.toString()
                ));
            }
        }
        return results.stream().filter(t -> t.receiptNo() != null && t.amount() != null).toList();
    }

    private void upsertEntry(LocalDate day, String receiptNo, String checkoutRequestId, BigDecimal amount,
                             LocalDateTime transactionDate, boolean safaricomExists, boolean pppoeExists,
                             boolean hotspotExists, String outcome, boolean resolved, String notes,
                             String phoneNumber, String customerName, String serviceType) {
        MpesaReconciliationEntry entry = reconciliationRepository.findByReconciliationDateAndReceiptNo(day, receiptNo)
                .orElseGet(MpesaReconciliationEntry::new);
        entry.setReconciliationDate(day);
        entry.setReceiptNo(receiptNo);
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

    private LocalDateTime parseDate(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDateTime.parse(value, DARAJA_DATE_TIME);
        } catch (Exception ex) {
            return null;
        }
    }

    private boolean isCompleted(JsonNode root) {
        String resultCode = text(root, "ResultCode", text(root, "ResponseCode", ""));
        return "0".equals(resultCode) || "COMPLETED".equalsIgnoreCase(text(root, "Status", ""));
    }

    public record DarajaTransaction(String receiptNo, String checkoutRequestId, BigDecimal amount,
                                    LocalDateTime transactionDate, String phoneNumber, String msisdn,
                                    String rawPayload) {
    }

    public record ReconciliationSummary(LocalDate day, int totalDaraja, int totalIbs, int matched,
                                        int unmatchedInIbs, int unmatchedInDaraja, int ambiguous,
                                        int autoHealedCount) {
    }

    public record MpesaStatusResponse(boolean completed, BigDecimal amount, String receiptNo,
                                      String transactionDate, String rawPayload) {
    }
}
