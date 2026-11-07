package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.domain.company.service.PaymentShortCodeDirectory;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Settles register lines that are payments IBS already holds (2026-11-07).
 * <p>
 * Safaricom reports a paid prompt (hotspot, PPPoE, TV) to the paybill's C2B address too, with
 * the prompt's account reference (IBS_HOTSPOT_5). The prompt's own callback records the payment,
 * sometimes after the C2B notification. Every few minutes, any line still open whose receipt IBS
 * now holds becomes "Already in IBS" for the company that holds it (or "System fee"). A prompt
 * payment IBS still has no record of after {@code paybill.register.prompt-grace-minutes} is left
 * for staff as "paid, but not in IBS": the customer paid and got nothing.
 * </p>
 * Without this, on a paybill whose Daraja Pull returns nothing, every hotspot sale stayed
 * "Needs review".
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaybillPromptMatcher {

    private static final String ACTOR = "job:paybill-prompt-matcher";

    private final JdbcTemplate jdbcTemplate;
    private final PaybillTransactionRegister register;
    private final PaymentShortCodeDirectory shortCodes;
    private final TenantRunner tenantRunner;

    @Value("${paybill.register.prompt-grace-minutes:30}")
    private int graceMinutes = 30;

    private record OpenLine(String receipt, String billRef, String shortCode, String outcome, String reason,
                            LocalDateTime createdAt) {
    }

    @Scheduled(fixedDelayString = "${paybill.register.match-delay-ms:300000}", initialDelayString = "${paybill.register.match-initial-delay-ms:120000}")
    public void run() {
        try {
            int[] counts = tenantRunner.callAsPlatform(ACTOR, () -> match(openLines(null)));
            if (counts[0] + counts[1] + counts[2] > 0) {
                log.info("PAYBILL_PROMPT_MATCHER recorded={} platform_fee={} not_in_ibs={}", counts[0], counts[1], counts[2]);
            }
        } catch (RuntimeException ex) {
            log.error("PAYBILL_PROMPT_MATCHER failed: {}", ex.getMessage(), ex);
        }
    }

    /** One receipt, straight away (the C2B confirmation). Never throws. */
    public void matchNow(String receipt) {
        try {
            tenantRunner.callAsPlatform(ACTOR, () -> match(openLines(receipt)));
        } catch (RuntimeException ex) {
            log.warn("[PAYBILL-REGISTER] receipt {} not matched now: {}", receipt, ex.getMessage());
        }
    }

    private List<OpenLine> openLines(String receipt) {
        String sql = "SELECT receipt_no, bill_ref, short_code, outcome, outcome_reason, created_at FROM paybill_transactions"
                + " WHERE outcome IN ('NEW', 'NEEDS_REVIEW') AND created_at > LOCALTIMESTAMP - INTERVAL '3 days'"
                + (receipt != null ? " AND receipt_no = upper(?)" : "") + " ORDER BY created_at LIMIT 2000";
        Object[] args = receipt != null ? new Object[] {receipt.trim()} : new Object[0];
        return jdbcTemplate.query(sql, (rs, row) -> new OpenLine(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getTimestamp(6).toLocalDateTime()), args);
    }

    /** @return lines made: already in IBS, system fee, paid but not in IBS */
    int[] match(List<OpenLine> lines) {
        int[] counts = new int[3];
        if (lines.isEmpty()) {
            return counts;
        }
        Map<String, String> owners = shortCodes.ownersOfReceipts(lines.stream().map(OpenLine::receipt).toList());
        LocalDateTime graceEnd = LocalDateTime.now(java.time.ZoneId.of("Africa/Nairobi")).minusMinutes(graceMinutes);
        for (OpenLine line : lines) {
            String owner = owners.get(line.receipt());
            if (PaymentShortCodeDirectory.PLATFORM_FEE.equals(owner)) {
                register.outcome(line.receipt(), PaybillTransactionRegister.PLATFORM_FEE, null, null);
                counts[1]++;
            } else if (owner != null) {
                UUID tenant = tenantRunner.tenantIdOf(owner);
                if (tenant != null) {
                    register.outcome(line.receipt(), PaybillTransactionRegister.RECORDED, null, tenant);
                    counts[0]++;
                }
            } else if (PaybillTransactionRegister.isPromptReference(line.billRef())
                    && line.createdAt().isBefore(graceEnd)
                    && !PaybillTransactionRegister.REASON_PROMPT_NOT_SETTLED.equals(line.reason())) {
                register.outcome(line.receipt(), PaybillTransactionRegister.NEEDS_REVIEW,
                        PaybillTransactionRegister.REASON_PROMPT_NOT_SETTLED, register.soleOwner(line.shortCode()));
                counts[2]++;
            }
        }
        return counts;
    }
}
