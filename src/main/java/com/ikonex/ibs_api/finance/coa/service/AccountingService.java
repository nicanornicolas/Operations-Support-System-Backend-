package com.ikonex.ibs_api.finance.coa.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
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
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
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

    /**
     * Legacy string aliases → canonical GAAP numeric codes. Every posting
     * method resolves both legs through {@link #canonical(String)} BEFORE the
     * idempotency guard and BEFORE saving, so the unique index
     * (source_type, source_id, account_code) is keyed on canonical codes and a
     * post-migration duplicate callback can never re-post under an alias.
     */
    private static final Map<String, String> CANONICAL_ACCOUNT_CODES = Map.of(
            M_PESA_RECEIVABLE, "1110",
            M_PESA_SETTLEMENT, "2100",
            "HOTSPOT_REVENUE", "4100",
            "PPPOE_REVENUE", "4200",
            "REFUND_REVENUE", "4400",
            "BANDWIDTH_COST", "5100",
            "OPERATING_EXPENSE", "6100",
            "WRITE_OFF_EXPENSE", "6500",
            "PETTY_CASH", "1130",
            "GENERIC_REVENUE", "4100"
    );

    private static String canonical(String accountCode) {
        if (accountCode == null) return null;
        return CANONICAL_ACCOUNT_CODES.getOrDefault(accountCode, accountCode);
    }

    private final AccountPostingRepository postingRepository;
    private final ChartOfAccountRepository accountRepository;
    private final CustomerRepository customerRepository;
    private final com.ikonex.ibs_api.security.service.ScopedQueryService scopedQueryService;
    private final com.ikonex.ibs_api.domain.investor.service.RevenueAllocationEngine revenueAllocationEngine;

    @Transactional
    public void postMpesaReceipt(PppoePayment payment) {
        String receivableAccount = canonical(M_PESA_RECEIVABLE);
        String revenueAccount = canonical(PPPOE_REVENUE);
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(SOURCE_MPESA_RECEIPT, payment.getId(), receivableAccount)) {
            log.info("Ledger already posted for PPPoE payment {} receipt {}", payment.getId(), payment.getMpesaReceipt());
            return;
        }
        BigDecimal amount = requirePositive(payment.getAmount(), "PPPoE payment amount");
        // R-03: never post a NULL-company ledger row. Resolve company from the
        // account when present, else from the paying customer; otherwise fail closed.
        String companyId = null;
        Long stationId = null;
        if (payment.getAccount() != null) {
            companyId = payment.getAccount().getCompanyId();
            stationId = payment.getAccount().getStationId();
        }
        if ((companyId == null || companyId.isBlank()) && payment.getCustomerId() != null) {
            Customer customer = customerRepository.findByCustomerId(payment.getCustomerId()).orElse(null);
            if (customer != null) {
                companyId = customer.getCompanyId();
            }
        }
        if (companyId == null || companyId.isBlank()) {
            throw new ApiException("No company context for PPPoE payment " + payment.getId(), HttpStatus.BAD_REQUEST);
        }
        LocalDateTime occurredAt = payment.getUpdatedAt() != null ? payment.getUpdatedAt() : payment.getCreatedAt();
        FinancialDimensions dimensions = FinancialDimensions.builder()
                .companyId(companyId)
                .stationId(stationId)
                .customerId(payment.getCustomerIdxno())
                .serviceType("PPPOE")
                .transactionId(payment.getId())
                .build();
        AccountPosting debit = posting(receivableAccount, SOURCE_MPESA_RECEIPT, payment.getId(), amount, occurredAt,
                "M-Pesa Receipt: " + payment.getMpesaReceipt());
        AccountPosting credit = posting(revenueAccount, SOURCE_MPESA_RECEIPT, payment.getId(), amount.negate(), occurredAt,
                "Revenue recognition: PPPoE payment id " + payment.getId());
        populateDimensions(debit, dimensions);
        populateDimensions(credit, dimensions);
        postingRepository.saveAll(List.of(debit, credit));
        log.info("Ledger postings committed for PPPoE payment {} receipt {}. Debit {} +{}, Credit {} -{}.",
                payment.getId(), payment.getMpesaReceipt(), receivableAccount, revenueAccount, amount, amount);
    }

    @Transactional
    public void postMpesaReceipt(TriggerPayment hotspotPayment, BigDecimal amount, String mpesaReceiptNo) {
        if (hotspotPayment.getId() == null) {
            throw new IllegalStateException("TriggerPayment UUID id is required before ledger posting");
        }
        // R-03: fail closed — no default-fallback company for GL postings.
        if (hotspotPayment.getCompanyId() == null || hotspotPayment.getCompanyId().isBlank()) {
            throw new ApiException("No company context for hotspot payment " + hotspotPayment.getId(), HttpStatus.BAD_REQUEST);
        }
        String receivableAccount = canonical(M_PESA_RECEIVABLE);
        String revenueAccount = canonical(HOTSPOT_REVENUE);
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(SOURCE_MPESA_RECEIPT, hotspotPayment.getId(), receivableAccount)) {
            log.info("Ledger already posted for hotspot payment id {} receipt {}", hotspotPayment.getId(), mpesaReceiptNo);
            return;
        }
        BigDecimal canonicalAmount = requirePositive(amount, "Hotspot payment amount");
        LocalDateTime occurredAt = hotspotPayment.getUpdatedAt() != null ? hotspotPayment.getUpdatedAt() : hotspotPayment.getDatecreated();
        FinancialDimensions dimensions = FinancialDimensions.builder()
                .companyId(hotspotPayment.getCompanyId())
                .stationId(hotspotPayment.getStationId())
                .routerId(hotspotPayment.getRouterId())
                .serviceType("HOTSPOT")
                .transactionId(hotspotPayment.getId())
                .build();
        AccountPosting debit = posting(receivableAccount, SOURCE_MPESA_RECEIPT, hotspotPayment.getId(), canonicalAmount, occurredAt,
                "M-Pesa Receipt: " + mpesaReceiptNo);
        AccountPosting credit = posting(revenueAccount, SOURCE_MPESA_RECEIPT, hotspotPayment.getId(), canonicalAmount.negate(), occurredAt,
                "Revenue recognition: hotspot payment id " + hotspotPayment.getId());
        populateDimensions(debit, dimensions);
        populateDimensions(credit, dimensions);
        postingRepository.saveAll(List.of(debit, credit));
        log.info("Ledger postings committed for hotspot payment id {} receipt {}. Debit {} +{}, Credit {} -{}.",
                hotspotPayment.getId(), mpesaReceiptNo, receivableAccount, revenueAccount, canonicalAmount, canonicalAmount);
    }

    @Transactional
    public void postExpense(Expense expense) {
        // R-03: fail closed — never post a NULL-company expense row.
        if (expense.getCompanyId() == null || expense.getCompanyId().isBlank()) {
            throw new ApiException("No company context for expense " + expense.getId(), HttpStatus.BAD_REQUEST);
        }
        String expenseAccount = canonical(mapExpenseAccount(expense.getCategory()));
        String settlementAccount = canonical(M_PESA_SETTLEMENT);
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(SOURCE_EXPENSE, expense.getId(), expenseAccount)) {
            log.info("Ledger already posted for expense {}", expense.getId());
            return;
        }
        BigDecimal amount = requirePositive(expense.getAmount(), "Expense amount");
        LocalDateTime occurredAt = expense.getExpenseDate() != null
                ? expense.getExpenseDate().atStartOfDay()
                : BusinessTime.nowEat();
        Long stationId = null;
        if (expense.getStationId() != null && !expense.getStationId().isBlank()) {
            try {
                stationId = Long.valueOf(expense.getStationId());
            } catch (NumberFormatException e) {
                log.warn("Expense {} has non-numeric station_id '{}'; posting without station dimension",
                        expense.getId(), expense.getStationId());
            }
        }
        FinancialDimensions dimensions = FinancialDimensions.builder()
                .companyId(expense.getCompanyId())
                .stationId(stationId)
                .build();
        AccountPosting debit = posting(expenseAccount, SOURCE_EXPENSE, expense.getId(), amount, occurredAt, expense.getDescription());
        AccountPosting credit = posting(settlementAccount, SOURCE_EXPENSE, expense.getId(), amount.negate(), occurredAt,
                "Settlement credit for expense " + expense.getId());
        populateDimensions(debit, dimensions);
        populateDimensions(credit, dimensions);
        postingRepository.saveAll(List.of(debit, credit));
        log.info("Ledger postings committed for expense {}. Debit {} +{}, Credit {} -{}.",
                expense.getId(), expenseAccount, amount, settlementAccount, amount);
    }

    public List<AccountBalanceProjection> getAllBalances() {
        // R-05: balances must honor RLS — SYSADMIN tenant-context switch or the
        // principal's JWT company scope; never a raw cross-tenant view read.
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        return scope == null
                ? postingRepository.findAllBalances()
                : postingRepository.findBalancesByCompany(scope);
    }

    public BigDecimal getTrialBalanceDelta() {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        return scope == null
                ? postingRepository.sumAllAmounts()
                : postingRepository.sumAllAmountsByCompany(scope);
    }

    /**
     * One balanced entry between two accounts of one company's books, with no other
     * dimension (so it is attributed to no router and no investor). Safe to repeat: an entry
     * already posted for this source is left alone.
     *
     * @return true when the entry was posted now, false when it was there already
     */
    @Transactional
    public boolean postEntry(UUID sourceId, String sourceType, BigDecimal amount, String companyCode,
                             String debitAccountCode, String creditAccountCode, String memo,
                             LocalDateTime occurredAt) {
        if (sourceId == null || sourceType == null || sourceType.isBlank() || companyCode == null || companyCode.isBlank()) {
            throw new IllegalArgumentException("A ledger entry needs its source and its company");
        }
        String debit = canonical(debitAccountCode);
        String credit = canonical(creditAccountCode);
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(sourceType, sourceId, debit)) {
            return false;
        }
        BigDecimal value = requirePositive(amount, "Entry amount");
        AccountPosting d = posting(debit, sourceType, sourceId, value, occurredAt, memo);
        AccountPosting c = posting(credit, sourceType, sourceId, value.negate(), occurredAt, memo);
        d.setCompanyId(companyCode);
        c.setCompanyId(companyCode);
        postingRepository.saveAll(List.of(d, c));
        return true;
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

    /**
     * Legacy alias→canonical resolution that lands AFTER this method returns —
     * not feasible inside the guard key. Callers pass revenue codes that may be
     * legacy aliases (e.g. {@code HOTSPOT_REVENUE} / {@code PPPOE_REVENUE} /
     * {@code GENERIC_REVENUE}); resolve the target revenue account here so the
     * {sourceType, sourceId, accountCode} idempotency key and the persisted rows
     * are always canonical.
     */
    @Transactional
    public void postPaymentSettlement(UUID transactionId, String sourceType, BigDecimal amount,
                                      FinancialDimensions dimensions, String revenueAccountCode) {
        String receivableAccount = canonical(M_PESA_RECEIVABLE);
        String targetRevenueAccount = canonical(resolveRevenueAccount(revenueAccountCode, dimensions));

        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(sourceType, transactionId, receivableAccount)) {
            log.info("Ledger already posted for transaction {}", transactionId);
            return;
        }

        BigDecimal canonicalAmount = requirePositive(amount, "Settlement amount");
        LocalDateTime occurredAt = BusinessTime.nowEat();

        AccountPosting debit = posting(receivableAccount, sourceType, transactionId, canonicalAmount, occurredAt,
                "M-Pesa Receipt: " + transactionId);
        AccountPosting credit = posting(targetRevenueAccount, sourceType, transactionId, canonicalAmount.negate(), occurredAt,
                "Revenue recognition: " + targetRevenueAccount + " transaction " + transactionId);

        populateDimensions(debit, dimensions);
        populateDimensions(credit, dimensions);

        postingRepository.saveAll(List.of(debit, credit));

        log.info("Ledger postings committed for transaction {}. Debit {} +{}, Credit {} -{}.",
                transactionId, receivableAccount, canonicalAmount, targetRevenueAccount, canonicalAmount);
    }

    /**
     * Additive manual-payment posting (cash / bank / paid voucher batches).
     *
     * Unlike {@link #postPaymentSettlement(UUID, String, BigDecimal, FinancialDimensions, String)}
     * which hardcodes the M-Pesa clearing account 1110 as the debit leg, this
     * method takes BOTH account codes from the caller so a cash (1130 Till) or
     * bank (1120 Bank) receipt never pollutes the M-Pesa clearing balance.
     *
     * Idempotency is keyed on the debit leg's {@code (source_type, source_id,
     * account_code)} triple — disjoint from every {@code MPESA_*} source key, so
     * a retried manual entry can never double-post. Debit/credit amounts are
     * balanced by construction (credit = negative debit).
     */
    @Transactional
    public void postManualPayment(UUID sourceId, String sourceType, BigDecimal amount,
                                  FinancialDimensions dimensions,
                                  String debitAccountCode, String revenueAccountCode) {
        if (sourceId == null || sourceType == null || sourceType.isBlank()) {
            throw new ApiException("Manual payment source id and type are required", HttpStatus.BAD_REQUEST);
        }
        String debit = canonical(debitAccountCode);
        String credit = canonical(revenueAccountCode);
        if (debit == null || credit == null) {
            throw new ApiException("Manual payment debit and credit accounts are required", HttpStatus.BAD_REQUEST);
        }
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(sourceType, sourceId, debit)) {
            log.info("Ledger already posted for manual source {} {}", sourceType, sourceId);
            return;
        }
        BigDecimal canonicalAmount = requirePositive(amount, "Manual payment amount");
        LocalDateTime occurredAt = BusinessTime.nowEat();

        AccountPosting d = posting(debit, sourceType, sourceId, canonicalAmount, occurredAt,
                "Manual receipt: " + sourceType + " " + sourceId);
        AccountPosting c = posting(credit, sourceType, sourceId, canonicalAmount.negate(), occurredAt,
                "Revenue recognition: " + credit + " transaction " + sourceId);
        populateDimensions(d, dimensions);
        populateDimensions(c, dimensions);
        postingRepository.saveAll(List.of(d, c));
        log.info("Ledger postings committed for manual source {} {}. Debit {} +{}, Credit {} -{}.",
                sourceType, sourceId, debit, canonicalAmount, credit, canonicalAmount);
    }

    private String resolveRevenueAccount(String revenueAccountCode, FinancialDimensions dimensions) {
        if (revenueAccountCode != null && !revenueAccountCode.isBlank()) {
            return revenueAccountCode;
        }
        if (dimensions != null && dimensions.getServiceType() != null) {
            return switch (dimensions.getServiceType().toUpperCase()) {
                case "TV" -> "4130";
                case "PPPOE" -> "4200";
                default -> "4100";
            };
        }
        return "4100";
    }

    /**
     * The system fees of one month-end statement: one expense entry per service and ONE
     * entry for the total owed. (Two separate postings of the same statement to the same
     * liability account are refused by the ledger's one-entry-per-source-and-account rule.)
     */
    @Transactional
    public void postInvestorFees(UUID transactionId, String sourceType, BigDecimal hotspotFee, BigDecimal pppoeFee,
                                 FinancialDimensions dimensions, String hotspotExpenseAccount,
                                 String pppoeExpenseAccount, String liabilityAccountCode) {
        String liability = canonical(liabilityAccountCode);
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(sourceType, transactionId, liability)) {
            log.info("Ledger already posted for investor fees of statement {}", transactionId);
            return;
        }
        LocalDateTime occurredAt = BusinessTime.nowEat();
        List<AccountPosting> postings = new java.util.ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        if (hotspotFee != null && hotspotFee.signum() > 0) {
            postings.add(posting(canonical(hotspotExpenseAccount), sourceType, transactionId, hotspotFee, occurredAt,
                    "System fee, hotspot: statement " + transactionId));
            total = total.add(hotspotFee);
        }
        if (pppoeFee != null && pppoeFee.signum() > 0) {
            postings.add(posting(canonical(pppoeExpenseAccount), sourceType, transactionId, pppoeFee, occurredAt,
                    "System fee, PPPoE: statement " + transactionId));
            total = total.add(pppoeFee);
        }
        if (postings.isEmpty()) {
            return;
        }
        postings.add(posting(liability, sourceType, transactionId, total.negate(), occurredAt,
                "System fees owed: statement " + transactionId));
        postings.forEach(p -> populateDimensions(p, dimensions));
        postingRepository.saveAll(postings);
        log.info("Ledger postings committed for investor fees of statement {}: total {}", transactionId, total);
    }

    public static final String SOURCE_REFUND = "REFUND";

    /**
     * A refund paid back to a customer: income of the refunded service goes down and so does
     * the money held. It carries the payment's company, router and service, so the router
     * owner's income for the month is reduced with it. Posted once per refund.
     */
    @Transactional
    public void postRefund(UUID refundId, BigDecimal amount, FinancialDimensions dimensions) {
        String service = dimensions.getServiceType() == null ? "" : dimensions.getServiceType().toUpperCase();
        String revenueAccount = switch (service) {
            case "TV" -> "4130";
            case "PPPOE" -> "4200";
            default -> "4100";
        };
        String cashAccount = canonical(M_PESA_RECEIVABLE);
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(SOURCE_REFUND, refundId, revenueAccount)) {
            log.info("Ledger already posted for refund {}", refundId);
            return;
        }
        BigDecimal value = requirePositive(amount, "Refund amount");
        LocalDateTime occurredAt = BusinessTime.nowEat();
        AccountPosting debit = posting(revenueAccount, SOURCE_REFUND, refundId, value, occurredAt,
                "Refund: income reversed, refund " + refundId);
        AccountPosting credit = posting(cashAccount, SOURCE_REFUND, refundId, value.negate(), occurredAt,
                "Refund: paid back, refund " + refundId);
        populateDimensions(debit, dimensions);
        populateDimensions(credit, dimensions);
        postingRepository.saveAll(List.of(debit, credit));
        log.info("Ledger postings committed for refund {}. Debit {} +{}, Credit {} -{}.",
                refundId, revenueAccount, value, cashAccount, value);
    }

    @Transactional
    public void postInvestorLiability(UUID transactionId, String sourceType, BigDecimal amount,
                                     FinancialDimensions dimensions, String expenseAccountCode, String liabilityAccountCode) {
        String canonicalExpense = canonical(expenseAccountCode);
        String canonicalLiability = canonical(liabilityAccountCode);
        if (postingRepository.existsBySourceTypeAndSourceIdAndAccountCode(sourceType, transactionId, canonicalExpense)) {
            log.info("Ledger already posted for investor liability transaction {}", transactionId);
            return;
        }

        BigDecimal canonicalAmount = requirePositive(amount, "Investor liability amount");
        LocalDateTime occurredAt = BusinessTime.nowEat();

        AccountPosting debit = posting(canonicalExpense, sourceType, transactionId, canonicalAmount, occurredAt,
                "Investor expense: " + transactionId);
        AccountPosting credit = posting(canonicalLiability, sourceType, transactionId, canonicalAmount.negate(), occurredAt,
                "Investor liability: " + transactionId);

        populateDimensions(debit, dimensions);
        populateDimensions(credit, dimensions);

        postingRepository.saveAll(List.of(debit, credit));

        log.info("Ledger postings committed for investor liability {}. Debit {} +{}, Credit {} -{}.",
                transactionId, canonicalExpense, canonicalAmount, canonicalLiability, canonicalAmount);
    }

    /**
     * An entry that names a router and no investor is credited to whoever owned that router
     * when the money moved. A router with no owner at that moment is the company's own, and
     * the entry stays without an investor.
     */
    private void attributeToRouterOwner(AccountPosting posting) {
        if (posting.getInvestorId() != null || posting.getRouterId() == null || posting.getOccurredAt() == null) {
            return;
        }
        revenueAllocationEngine.getOwnershipRecord(posting.getRouterId(), posting.getOccurredAt())
                .ifPresent(owner -> {
                    posting.setInvestorId(owner.getInvestorId());
                    posting.setInvestorAgreementId(owner.getAgreementId());
                });
    }

    private void populateDimensions(AccountPosting posting, FinancialDimensions dimensions) {
        if (dimensions == null) return;
        posting.setCompanyId(dimensions.getCompanyId());
        posting.setRegionId(dimensions.getRegionId());
        posting.setLocationId(dimensions.getLocationId());
        posting.setStationId(dimensions.getStationId());
        posting.setRouterId(dimensions.getRouterId());
        posting.setInvestorId(dimensions.getInvestorId());
        posting.setInvestorAgreementId(dimensions.getInvestorAgreementId());
        attributeToRouterOwner(posting);
        posting.setServiceType(dimensions.getServiceType());
        posting.setPackageId(dimensions.getPackageId());
        posting.setPppoePackageId(dimensions.getPppoePackageId());
        posting.setCustomerId(dimensions.getCustomerId());
        posting.setTransactionId(dimensions.getTransactionId());
    }
}
