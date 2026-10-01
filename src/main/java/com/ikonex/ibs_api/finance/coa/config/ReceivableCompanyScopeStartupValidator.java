package com.ikonex.ibs_api.finance.coa.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Reports M-Pesa receivable postings that carry no company.
 *
 * The Payments Ledger scopes 1110 debits with {@code ap.company_id = <caller's company>},
 * so a posting with a NULL company does not show up as a degraded row -- it does not show
 * up at all, in any company-scoped view, while the money is real and the GL is balanced.
 * That is silent revenue loss in the UI, which is why it is worth shouting about at boot.
 *
 * This WARNs, never throws. The write-time guard in
 * {@code AccountingService.postPaymentSettlement} is what stops new unscoped postings;
 * this only reports historical rows that predate the company-aware columns, and refusing
 * to boot over them would turn a display gap into an outage.
 */
@Slf4j
@Component
@Order(6)
@RequiredArgsConstructor
public class ReceivableCompanyScopeStartupValidator implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;

    @Value("${spring.flyway.enabled:true}")
    private boolean flywayEnabled;

    @Override
    public void run(ApplicationArguments args) {
        Long unscoped;
        try {
            unscoped = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM account_postings
                    WHERE account_code = '1110' AND company_id IS NULL
                    """, Long.class);
        } catch (DataAccessException e) {
            if (!flywayEnabled) {
                log.info("Receivable company-scope validation skipped: account_postings is unavailable while Flyway is disabled.");
                return;
            }
            throw e;
        }

        if (unscoped == null || unscoped == 0L) {
            log.info("Receivable company-scope validation passed: every 1110 posting carries a company.");
            return;
        }

        log.warn("{} M-Pesa receivable posting(s) carry no company_id and are therefore invisible in every "
                        + "company-scoped Payments Ledger view. They predate the company-aware posting columns; "
                        + "the backfill in V2026093011 only stamps a company where the source row still resolves. "
                        + "Resolve the remaining source rows, or re-run the reconciliation force-post for each receipt.",
                unscoped);
    }
}
