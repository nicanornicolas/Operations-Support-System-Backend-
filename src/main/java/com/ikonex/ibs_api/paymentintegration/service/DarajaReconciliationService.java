package com.ikonex.ibs_api.paymentintegration.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.paymentintegration.config.MpesaConfig;
import com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry;
import com.ikonex.ibs_api.paymentintegration.entity.MpesaTransactionStatusAudit;
import com.ikonex.ibs_api.paymentintegration.repository.MpesaReconciliationEntryRepository;
import com.ikonex.ibs_api.paymentintegration.repository.MpesaTransactionStatusAuditRepository;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.reactive.function.client.WebClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    private final MpesaTransactionStatusAuditRepository auditRepository;
    private final MpesaReconciliationEntryRepository reconciliationRepository;

    @CircuitBreaker(name = "darajaPull", fallbackMethod = "pullTransactionsFallback")
    @Retry(name = "darajaCall")
    public List<DarajaTransaction> pullTransactionsForWindow(LocalDateTime from, LocalDateTime to) {
        try {
            String rawPayload = webClientBuilder.build()
                    .post()
                    .uri(mpesaConfig.getPullTransactionsUrl())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + mpesaService.getAuthToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of(
                            "ShortCode", mpesaConfig.getShortcode(),
                            "StartDate", from.format(DARAJA_DATE_TIME),
                            "EndDate", to.format(DARAJA_DATE_TIME),
                            "OffSet", 0
                    ))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            auditRepository.save(MpesaTransactionStatusAudit.builder()
                    .statusSource("PULL_TRANSACTIONS")
                    .rawPayload(rawPayload == null ? "{}" : rawPayload)
                    .build());
            return parseTransactions(rawPayload);
        } catch (Exception ex) {
            throw new ReconciliationException("Daraja PullTransactions failed", ex);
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

        for (DarajaTransaction transaction : darajaTransactions) {
            darajaReceipts.add(transaction.receiptNo());
            boolean pppoeExists = pppoePaymentRepository.findByMpesaReceipt(transaction.receiptNo()).isPresent();
            boolean hotspotExists = triggerPaymentRepository.findByMpesaReceipt(transaction.receiptNo()).isPresent();
            String outcome;
            boolean resolved;
            String notes;
            if (pppoeExists && hotspotExists) {
                outcome = "AMBIGUOUS";
                resolved = false;
                notes = "Receipt exists in both PPPoE and hotspot payment tables";
                ambiguous++;
            } else if (pppoeExists || hotspotExists) {
                outcome = "MATCHED";
                resolved = true;
                notes = "Auto-matched on receipt number";
                matched++;
            } else {
                outcome = "UNMATCHED_IN_IBS";
                resolved = false;
                notes = "Auto-heal skipped: cannot determine PPPoE vs Hotspot from available data. Manual review required.";
                unmatchedInIbs++;
            }
            upsertEntry(day, transaction.receiptNo(), transaction.checkoutRequestId(), transaction.amount(),
                    transaction.transactionDate(), true, pppoeExists, hotspotExists, outcome, resolved, notes);
        }

        int unmatchedInDaraja = 0;
        for (var payment : pppoePaymentRepository.findByStatusAndCreatedAtBetween(PppoePaymentStatus.COMPLETED, start, end)) {
            if (payment.getMpesaReceipt() != null && !darajaReceipts.contains(payment.getMpesaReceipt())) {
                unmatchedInDaraja++;
                upsertEntry(day, payment.getMpesaReceipt(), payment.getCheckoutRequestId(), payment.getAmount(),
                        payment.getUpdatedAt(), false, true, false, "UNMATCHED_IN_DARAJA", false,
                        "Payment exists in IBS but not in Daraja PullTransactions. Requires manual audit.");
            }
        }
        for (var payment : triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(start, end)) {
            if (payment.getMpesaReceipt() != null && !darajaReceipts.contains(payment.getMpesaReceipt())) {
                unmatchedInDaraja++;
                upsertEntry(day, payment.getMpesaReceipt(), payment.getCheckoutRequestId(), payment.getAmount(),
                        payment.getUpdatedAt(), false, false, true, "UNMATCHED_IN_DARAJA", false,
                        "Payment exists in IBS but not in Daraja PullTransactions. Requires manual audit.");
            }
        }

        ReconciliationSummary summary = new ReconciliationSummary(day, darajaTransactions.size(),
                pppoePaymentRepository.findByStatusAndCreatedAtBetween(PppoePaymentStatus.COMPLETED, start, end).size()
                        + triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(start, end).size(),
                matched, unmatchedInIbs, unmatchedInDaraja, ambiguous, 0);
        log.info("Reconciliation for date {} SUMMARY: {}", day, summary);
        return summary;
    }

    @CircuitBreaker(name = "darajaQuery", fallbackMethod = "queryStatusFallback")
    @Retry(name = "darajaCall")
    public MpesaStatusResponse queryTransactionStatus(String checkoutRequestId, String receiptNo) {
        try {
            String rawPayload = webClientBuilder.build()
                    .post()
                    .uri(mpesaConfig.getQueryTransactionStatusUrl())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + mpesaService.getAuthToken())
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
                        text(node, "MSISDN", null)
                ));
            }
        }
        return results.stream().filter(t -> t.receiptNo() != null && t.amount() != null).toList();
    }

    private void upsertEntry(LocalDate day, String receiptNo, String checkoutRequestId, BigDecimal amount,
                             LocalDateTime transactionDate, boolean safaricomExists, boolean pppoeExists,
                             boolean hotspotExists, String outcome, boolean resolved, String notes) {
        MpesaReconciliationEntry entry = reconciliationRepository.findByReconciliationDateAndReceiptNo(day, receiptNo)
                .orElseGet(MpesaReconciliationEntry::new);
        entry.setReconciliationDate(day);
        entry.setReceiptNo(receiptNo);
        entry.setCheckoutRequestId(checkoutRequestId);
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
                                    LocalDateTime transactionDate, String phoneNumber, String msisdn) {
    }

    public record ReconciliationSummary(LocalDate day, int totalDaraja, int totalIbs, int matched,
                                        int unmatchedInIbs, int unmatchedInDaraja, int ambiguous,
                                        int autoHealedCount) {
    }

    public record MpesaStatusResponse(boolean completed, BigDecimal amount, String receiptNo,
                                      String transactionDate, String rawPayload) {
    }
}
