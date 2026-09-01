package com.ikonex.ibs_api.finance.coa.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import com.ikonex.ibs_api.finance.coa.repository.AccountBalanceProjection;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.finance.coa.repository.ChartOfAccountRepository;
import com.ikonex.ibs_api.finance.expense.entity.Expense;
import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategory;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AccountingService {
    private static final String SOURCE_MPESA_RECEIPT = "MPESA_RECEIPT";
    private static final String SOURCE_EXPENSE = "EXPENSE";
    private static final String M_PESA_RECEIVABLE = "M_PESA_RECEIVABLE";
    private static final String M_PESA_SETTLEMENT = "M_PESA_SETTLEMENT";
    private static final String PPPOE_REVENUE = "PPPOE_REVENUE";
    private static final String HOTSPOT_REVENUE = "HOTSPOT_REVENUE";

    private final AccountPostingRepository postingRepository;
    private final ChartOfAccountRepository accountRepository;

    @Transactional
    public void postMpesaReceipt(PppoePayment payment) {
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(SOURCE_MPESA_RECEIPT, payment.getId(), M_PESA_RECEIVABLE)) {
            log.info("Ledger already posted for PPPoE payment {} receipt {}", payment.getId(), payment.getMpesaReceipt());
            return;
        }
        BigDecimal amount = requirePositive(payment.getAmount(), "PPPoE payment amount");
        LocalDateTime occurredAt = payment.getUpdatedAt() != null ? payment.getUpdatedAt() : payment.getCreatedAt();
        postingRepository.saveAll(List.of(
                posting(M_PESA_RECEIVABLE, SOURCE_MPESA_RECEIPT, payment.getId(), amount, occurredAt,
                        "M-Pesa Receipt: " + payment.getMpesaReceipt()),
                posting(PPPOE_REVENUE, SOURCE_MPESA_RECEIPT, payment.getId(), amount.negate(), occurredAt,
                        "Revenue recognition: PPPoE payment id " + payment.getId())
        ));
        log.info("Ledger postings committed for PPPoE payment {} receipt {}. Debit M_PESA_RECEIVABLE +{}, Credit PPPOE_REVENUE -{}.",
                payment.getId(), payment.getMpesaReceipt(), amount, amount);
    }

    @Transactional
    public void postMpesaReceipt(TriggerPayment hotspotPayment, BigDecimal amount, String mpesaReceiptNo) {
        if (hotspotPayment.getId() == null) {
            throw new IllegalStateException("TriggerPayment UUID id is required before ledger posting");
        }
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(SOURCE_MPESA_RECEIPT, hotspotPayment.getId(), M_PESA_RECEIVABLE)) {
            log.info("Ledger already posted for hotspot payment id {} receipt {}", hotspotPayment.getId(), mpesaReceiptNo);
            return;
        }
        BigDecimal canonicalAmount = requirePositive(amount, "Hotspot payment amount");
        LocalDateTime occurredAt = hotspotPayment.getUpdatedAt() != null ? hotspotPayment.getUpdatedAt() : hotspotPayment.getDatecreated();
        postingRepository.saveAll(List.of(
                posting(M_PESA_RECEIVABLE, SOURCE_MPESA_RECEIPT, hotspotPayment.getId(), canonicalAmount, occurredAt,
                        "M-Pesa Receipt: " + mpesaReceiptNo),
                posting(HOTSPOT_REVENUE, SOURCE_MPESA_RECEIPT, hotspotPayment.getId(), canonicalAmount.negate(), occurredAt,
                        "Revenue recognition: hotspot payment id " + hotspotPayment.getId())
        ));
        log.info("Ledger postings committed for hotspot payment id {} receipt {}. Debit M_PESA_RECEIVABLE +{}, Credit HOTSPOT_REVENUE -{}.",
                hotspotPayment.getId(), mpesaReceiptNo, canonicalAmount, canonicalAmount);
    }

    @Transactional
    public void postExpense(Expense expense) {
        String expenseAccount = mapExpenseAccount(expense.getCategory());
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(SOURCE_EXPENSE, expense.getId(), expenseAccount)) {
            log.info("Ledger already posted for expense {}", expense.getId());
            return;
        }
        BigDecimal amount = requirePositive(expense.getAmount(), "Expense amount");
        LocalDateTime occurredAt = expense.getExpenseDate() != null
                ? expense.getExpenseDate().atStartOfDay()
                : BusinessTime.nowEat();
        postingRepository.saveAll(List.of(
                posting(expenseAccount, SOURCE_EXPENSE, expense.getId(), amount, occurredAt, expense.getDescription()),
                posting(M_PESA_SETTLEMENT, SOURCE_EXPENSE, expense.getId(), amount.negate(), occurredAt,
                        "Settlement credit for expense " + expense.getId())
        ));
        log.info("Ledger postings committed for expense {}. Debit {} +{}, Credit M_PESA_SETTLEMENT -{}.",
                expense.getId(), expenseAccount, amount, amount);
    }

    public List<AccountBalanceProjection> getAllBalances() {
        return postingRepository.findAllBalances();
    }

    public BigDecimal getTrialBalanceDelta() {
        return postingRepository.sumAllAmounts();
    }

    private AccountPosting posting(String accountCode,
                                   String sourceType,
                                   java.util.UUID sourceId,
                                   BigDecimal amount,
                                   LocalDateTime occurredAt,
                                   String memo) {
        accountRepository.findByCode(accountCode)
                .orElseThrow(() -> new IllegalStateException("Chart of account missing: " + accountCode));
        return AccountPosting.builder()
                .accountCode(accountCode)
                .sourceType(sourceType)
                .sourceId(sourceId)
                .amount(amount)
                .currency("KES")
                .occurredAt(occurredAt != null ? occurredAt : BusinessTime.nowEat())
                .memo(memo)
                .build();
    }

    private BigDecimal requirePositive(BigDecimal amount, String field) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return amount;
    }

    private String mapExpenseAccount(ExpenseCategory category) {
        if (category == null) {
            return "OPERATING_EXPENSE";
        }
        return switch (category) {
            case UTILITIES -> "BANDWIDTH_COST";
            default -> "OPERATING_EXPENSE";
        };
    }

    @Transactional
    public void postPaymentSettlement(UUID transactionId, String sourceType, BigDecimal amount,
                                     FinancialDimensions dimensions, String revenueAccountCode) {
        String receivableAccount = "M_PESA_RECEIVABLE";

        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(sourceType, transactionId, receivableAccount)) {
            log.info("Ledger already posted for transaction {}", transactionId);
            return;
        }

        BigDecimal canonicalAmount = requirePositive(amount, "Settlement amount");
        LocalDateTime occurredAt = BusinessTime.nowEat();

        // Determine target revenue account
        String targetRevenueAccount = revenueAccountCode;
        if (targetRevenueAccount == null || targetRevenueAccount.isBlank()) {
            if (dimensions != null && dimensions.getServiceType() != null) {
                if ("TV".equalsIgnoreCase(dimensions.getServiceType())) {
                    targetRevenueAccount = "4130";
                } else if ("PPPOE".equalsIgnoreCase(dimensions.getServiceType())) {
                    targetRevenueAccount = "4200";
                } else {
                    targetRevenueAccount = "4100";
                }
            } else {
                targetRevenueAccount = "4100";
            }
        }

        AccountPosting debit = posting(receivableAccount, sourceType, transactionId, canonicalAmount, occurredAt,
                "M-Pesa Receipt: " + transactionId);
        AccountPosting credit = posting(targetRevenueAccount, sourceType, transactionId, canonicalAmount.negate(), occurredAt,
                "Revenue recognition: " + targetRevenueAccount + " transaction " + transactionId);

        populateDimensions(debit, dimensions);
        populateDimensions(credit, dimensions);

        postingRepository.saveAll(List.of(debit, credit));

        log.info("Ledger postings committed for transaction {}. Debit M_PESA_RECEIVABLE +{}, Credit {} -{}.",
                transactionId, canonicalAmount, targetRevenueAccount, canonicalAmount);
    }

    @Transactional
    public void postInvestorLiability(UUID transactionId, String sourceType, BigDecimal amount,
                                     FinancialDimensions dimensions, String expenseAccountCode, String liabilityAccountCode) {
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(sourceType, transactionId, expenseAccountCode)) {
            log.info("Ledger already posted for investor liability transaction {}", transactionId);
            return;
        }

        BigDecimal canonicalAmount = requirePositive(amount, "Investor liability amount");
        LocalDateTime occurredAt = BusinessTime.nowEat();

        AccountPosting debit = posting(expenseAccountCode, sourceType, transactionId, canonicalAmount, occurredAt,
                "Investor expense: " + transactionId);
        AccountPosting credit = posting(liabilityAccountCode, sourceType, transactionId, canonicalAmount.negate(), occurredAt,
                "Investor liability: " + transactionId);

        populateDimensions(debit, dimensions);
        populateDimensions(credit, dimensions);

        postingRepository.saveAll(List.of(debit, credit));

        log.info("Ledger postings committed for investor liability {}. Debit {} +{}, Credit {} -{}.",
                transactionId, expenseAccountCode, canonicalAmount, liabilityAccountCode, canonicalAmount);
    }

    private void populateDimensions(AccountPosting posting, FinancialDimensions dimensions) {
        if (dimensions == null) return;
        posting.setCompanyId(dimensions.getCompanyId());
        posting.setRegionId(dimensions.getRegionId());
        posting.setLocationId(dimensions.getLocationId());
        posting.setStationId(dimensions.getStationId());
        posting.setRouterId(dimensions.getRouterId());
        posting.setInvestorId(dimensions.getInvestorId());
        posting.setServiceType(dimensions.getServiceType());
        posting.setPackageId(dimensions.getPackageId());
        posting.setPppoePackageId(dimensions.getPppoePackageId());
        posting.setCustomerId(dimensions.getCustomerId());
        posting.setTransactionId(dimensions.getTransactionId());
    }
}
