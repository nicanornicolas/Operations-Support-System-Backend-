package com.ikonex.ibs_api.domain.platformfee;

import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Keeps the platform's own books (blueprint 16.1): every entry of the system-fee register
 * becomes a balanced entry in the ledger of the platform entity, and a payment also clears
 * what the paying company owed in that company's ledger.
 * <pre>
 *   charge    platform:  Dr 1250 System Fee Receivable   Cr 4700 System Fee Income
 *             (the company's side, expense against 2300, is posted with its statement)
 *   payment   platform:  Dr cash account                 Cr 1250 System Fee Receivable
 *             company:   Dr 2300 fee owed                Cr cash account
 * </pre>
 * The register stays the source of truth. This service only ever adds the ledger entries a
 * register entry does not have yet, so it can be run at any time and as often as wanted:
 * after each charge or payment, every night, and once to bring earlier entries in.
 * Entries of the platform carry no investor, so an investor login can never read them.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformLedgerService {

    /** Source of the platform's own entry for a register row. */
    public static final String SOURCE_PLATFORM = "PLATFORM_FEE";
    /** Source of the paying company's entry for a payment (or adjustment) in the register. */
    public static final String SOURCE_COMPANY_SETTLEMENT = "PLATFORM_FEE_PAYMENT";

    static final String RECEIVABLE = "1250";
    static final String FEE_INCOME = "4700";
    /** What a company owes the platform sits here since the statements post to it. */
    static final String COMPANY_FEE_OWED = "2300";
    static final String COMPANY_FEE_EXPENSE = "7110";

    private static final String ACTOR = "platform-ledger";

    private final JdbcTemplate jdbc;
    private final CompanyWork companyWork;
    private final AccountingService accountingService;
    private final PlatformEntity platformEntity;

    record RegisterEntry(UUID id, UUID tenantId, String companyCode, String agreementCode, String type,
                                 BigDecimal amount, String period, String reference, String method,
                                 LocalDateTime createdAt, boolean onPlatform, boolean onCompany) { }

    /** Runs {@link #sync()} once the current transaction has committed; at once when there is none. */
    public void syncAfterCommit() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            syncQuietly();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                syncQuietly();
            }
        });
    }

    /** Never lets a ledger fault undo or fail the fee work that triggered it; the next run catches up. */
    public void syncQuietly() {
        try {
            sync();
        } catch (RuntimeException ex) {
            log.error("PLATFORM_LEDGER sync failed; register entries stay as they are and are picked up by the "
                    + "next run: {}", ex.getMessage(), ex);
        }
    }

    /**
     * Posts every register entry that is not in the ledgers yet.
     *
     * @return how many register entries were posted this time
     */
    public int sync() {
        PlatformEntity.Ref platform = platformEntity.find().orElse(null);
        if (platform == null) {
            log.info("PLATFORM_LEDGER no platform entity is set up; nothing posted");
            return 0;
        }
        // platform scope reads every company's register and ledger, and writes nothing
        List<RegisterEntry> pending = companyWork.callUnder(null, ACTOR, () -> jdbc.query("""
                SELECT e.id, e.tenant_id, c.code, a.agreement_code, e.entry_type, e.amount, e.period_year_month,
                       e.reference, e.method, e.created_at,
                       EXISTS (SELECT 1 FROM account_postings p
                                WHERE p.source_type = ? AND p.source_id = e.id) AS on_platform,
                       EXISTS (SELECT 1 FROM account_postings p
                                WHERE p.source_type = ? AND p.source_id = e.id) AS on_company
                  FROM platform_fee_entries e
                  JOIN companies c ON c.id = e.tenant_id
                  JOIN investor_agreements a ON a.id = e.agreement_id
                 ORDER BY e.created_at, e.id
                """, (rs, n) -> new RegisterEntry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getBigDecimal(6), rs.getString(7),
                rs.getString(8), rs.getString(9), rs.getTimestamp(10).toLocalDateTime(),
                rs.getBoolean(11), rs.getBoolean(12)), SOURCE_PLATFORM, SOURCE_COMPANY_SETTLEMENT));

        int posted = 0;
        for (RegisterEntry entry : pending) {
            boolean charge = "CHARGE".equals(entry.type());
            // a statement already posted the company's side of its charge
            boolean companySideDue = !charge && !entry.onCompany();
            if (entry.onPlatform() && !companySideDue) {
                continue;
            }
            try {
                if (!entry.onPlatform()) {
                    companyWork.runUnder(platform.id(), ACTOR, () -> postPlatformSide(platform, entry));
                }
                if (companySideDue) {
                    companyWork.runUnder(entry.tenantId(), ACTOR, () -> postCompanySide(entry));
                }
                posted++;
            } catch (RuntimeException ex) {
                log.error("PLATFORM_LEDGER register entry {} ({} {}) could not be posted: {}", entry.id(),
                        entry.companyCode(), entry.type(), ex.getMessage(), ex);
            }
        }
        if (posted > 0) {
            log.info("PLATFORM_LEDGER posted {} register entr{} to the ledgers", posted, posted == 1 ? "y" : "ies");
        }
        return posted;
    }

    private void postPlatformSide(PlatformEntity.Ref platform, RegisterEntry entry) {
        BigDecimal amount = entry.amount().abs();
        String about = entry.companyCode() + " " + entry.agreementCode();
        if ("PAYMENT".equals(entry.type())) {
            accountingService.postEntry(entry.id(), SOURCE_PLATFORM, amount, platform.code(),
                    cashAccount(entry.method()), RECEIVABLE,
                    "System fee received: " + about + ", ref " + entry.reference(), entry.createdAt());
        } else if (entry.amount().signum() > 0) {
            // a charge, or an adjustment that adds to what is owed
            accountingService.postEntry(entry.id(), SOURCE_PLATFORM, amount, platform.code(), RECEIVABLE, FEE_INCOME,
                    "System fee " + ("CHARGE".equals(entry.type()) ? "charged" : "adjusted up") + ": " + about
                            + (entry.period() != null ? ", " + entry.period() : ""), entry.createdAt());
        } else {
            accountingService.postEntry(entry.id(), SOURCE_PLATFORM, amount, platform.code(), FEE_INCOME, RECEIVABLE,
                    "System fee adjusted down: " + about, entry.createdAt());
        }
    }

    private void postCompanySide(RegisterEntry entry) {
        BigDecimal amount = entry.amount().abs();
        if ("PAYMENT".equals(entry.type())) {
            accountingService.postEntry(entry.id(), SOURCE_COMPANY_SETTLEMENT, amount, entry.companyCode(),
                    COMPANY_FEE_OWED, cashAccount(entry.method()),
                    "System fee paid: " + entry.agreementCode() + ", ref " + entry.reference(), entry.createdAt());
        } else if (entry.amount().signum() > 0) {
            accountingService.postEntry(entry.id(), SOURCE_COMPANY_SETTLEMENT, amount, entry.companyCode(),
                    COMPANY_FEE_EXPENSE, COMPANY_FEE_OWED,
                    "System fee adjusted up: " + entry.agreementCode(), entry.createdAt());
        } else {
            accountingService.postEntry(entry.id(), SOURCE_COMPANY_SETTLEMENT, amount, entry.companyCode(),
                    COMPANY_FEE_OWED, COMPANY_FEE_EXPENSE,
                    "System fee adjusted down: " + entry.agreementCode(), entry.createdAt());
        }
    }

    /** 1120 bank, 1130 cash, otherwise 1110 M-Pesa: the method is free text typed with the payment. */
    static String cashAccount(String method) {
        String m = method == null ? "" : method.toLowerCase();
        if (m.contains("bank") || m.contains("eft") || m.contains("rtgs") || m.contains("cheque")) {
            return "1120";
        }
        if (m.contains("cash")) {
            return "1130";
        }
        return "1110";
    }
}
