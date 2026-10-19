package com.ikonex.ibs_api.bulkalerts.core.delivery;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.DeliveryStatus;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertLog;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertSetup;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertBatchRepository;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertRepository;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertLogRepository;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertSetupRepository;
import com.ikonex.ibs_api.bulkalerts.core.service.InboxService;
import com.ikonex.ibs_api.bulkalerts.core.service.SetupResolver;
import com.ikonex.ibs_api.bulkalerts.core.support.ContactNormalizer;
import com.ikonex.ibs_api.bulkalerts.core.support.SecretCipher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Sends one claimed message and records the outcome. The provider call happens
 * outside any database transaction (a slow SMS gateway must not hold DB locks);
 * only the short status update is transactional.
 */
@Slf4j
@Component
public class DeliveryProcessor {

    private static final Duration MAX_BACKOFF = Duration.ofHours(6);
    private static final int MAX_TEXT = 2000;

    private final BulkAlertLogRepository logs;
    private final BulkAlertSetupRepository setups;
    private final BulkAlertBatchRepository batches;
    private final BulkAlertRepository alerts;
    private final SetupResolver setupResolver;
    private final SenderRegistry senders;
    private final SecretCipher cipher;
    private final InboxService inbox;
    private final TransactionTemplate tx;

    public DeliveryProcessor(BulkAlertLogRepository logs, BulkAlertSetupRepository setups,
                             BulkAlertBatchRepository batches, BulkAlertRepository alerts,
                             SetupResolver setupResolver,
                             SenderRegistry senders, SecretCipher cipher, InboxService inbox,
                             PlatformTransactionManager txManager) {
        this.logs = logs;
        this.setups = setups;
        this.batches = batches;
        this.alerts = alerts;
        this.setupResolver = setupResolver;
        this.senders = senders;
        this.cipher = cipher;
        this.inbox = inbox;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Never throws: every problem ends as a recorded retry or failure. */
    public void process(Long logId) {
        BulkAlertLog entry = logs.findById(logId).orElse(null);
        if (entry == null || entry.getStatus() != DeliveryStatus.SENDING) {
            return;
        }
        try {
            deliver(entry);
        } catch (Exception e) {
            log.error("[BulkAlerts] Unexpected error delivering message {}", logId, e);
            finish(entry, SendResult.retry("Unexpected error: " + e.getMessage(), null));
        }
    }

    private void deliver(BulkAlertLog entry) {
        BulkAlertSetup setup = null;
        ChannelSender.SetupSecrets secrets = ChannelSender.SetupSecrets.NONE;

        if (entry.getChannel().requiresSetup()) {
            Optional<BulkAlertSetup> resolved = currentSetup(entry);
            if (resolved.isEmpty()) {
                finish(entry, SendResult.permanentFailure(
                        SetupResolver.noSetupReason(entry.getTenantId(), entry.getChannel()), null));
                return;
            }
            setup = resolved.get();
            if (dailyLimitReached(setup)) {
                deferToTomorrow(entry, setup);
                return;
            }
            try {
                secrets = new ChannelSender.SetupSecrets(cipher.decrypt(setup.getSmsApiKey()), cipher.decrypt(setup.getMailPassword()));
            } catch (BulkAlertException e) {
                finish(entry, SendResult.permanentFailure(e.getMessage(), null));
                return;
            }
        }

        String provider = setup == null ? null : setup.getProvider();
        Optional<ChannelSender> sender = senders.find(entry.getChannel(), provider);
        if (sender.isEmpty()) {
            finish(entry, SendResult.permanentFailure("No sender installed for provider " + provider + ".", null));
            return;
        }

        ChannelSender.OutboundMessage message = outbound(entry);
        SendResult result = sender.get().send(message, setup, secrets);
        if (setup != null) {
            entry.setSetupId(setup.getIdxno());
            entry.setProvider(setup.getProvider());
        }
        finish(entry, result);
    }

    /**
     * The setup chosen at queue time, or a fresh resolution if it was since
     * disabled or deleted (e.g. company removed its SMS setup: fall back to platform).
     */
    private Optional<BulkAlertSetup> currentSetup(BulkAlertLog entry) {
        if (entry.getSetupId() != null) {
            Optional<BulkAlertSetup> original = setups.findById(entry.getSetupId()).filter(BulkAlertSetup::isActive);
            if (original.isPresent()) {
                return original;
            }
        }
        return setupResolver.resolve(entry.getTenantId(), entry.getChannel(), null).map(SetupResolver.Resolved::setup);
    }

    private boolean dailyLimitReached(BulkAlertSetup setup) {
        return setup.getDailyLimit() != null
                && logs.countSentSince(setup.getIdxno(), LocalDate.now().atStartOfDay()) >= setup.getDailyLimit();
    }

    /** Daily cap hit: wait until tomorrow without using up a retry attempt. */
    private void deferToTomorrow(BulkAlertLog entry, BulkAlertSetup setup) {
        tx.executeWithoutResult(status -> {
            BulkAlertLog row = logs.findById(entry.getIdxno()).orElseThrow();
            row.setStatus(DeliveryStatus.PENDING);
            row.setAttempts(Math.max(0, row.getAttempts() - 1));
            row.setLockedUntil(null);
            row.setNextAttemptAt(LocalDate.now().plusDays(1).atTime(0, 5));
            row.setErrorMessage("Daily limit of " + setup.getDailyLimit() + " reached for setup '" + setup.getName()
                    + "'; will send tomorrow.");
        });
    }

    private ChannelSender.OutboundMessage outbound(BulkAlertLog entry) {
        String subject = entry.getSubject();
        String body = entry.getMessage();
        if (entry.getBodyEncrypted() != null) {
            String real = cipher.decrypt(entry.getBodyEncrypted());
            int split = real.indexOf('\u0000');
            if (split >= 0) {
                subject = real.substring(0, split);
                body = real.substring(split + 1);
            } else {
                body = real;
            }
        }
        return new ChannelSender.OutboundMessage(entry.getIdxno(), entry.getRecipient(), entry.getRecipientName(), subject, body);
    }

    private void finish(BulkAlertLog entry, SendResult result) {
        LocalDateTime now = LocalDateTime.now();
        BulkAlertLog saved = tx.execute(status -> {
            BulkAlertLog row = logs.findById(entry.getIdxno()).orElseThrow();
            row.setLockedUntil(null);
            row.setSetupId(entry.getSetupId());
            row.setProvider(entry.getProvider());
            row.setProviderResponse(truncate(result.providerResponse()));
            if (result.success()) {
                row.setStatus(DeliveryStatus.SENT);
                row.setSentAt(now);
                row.setProviderMessageId(truncate(result.providerMessageId(), 100));
                row.setCost(result.cost());
                row.setErrorMessage(null);
                row.setBodyEncrypted(null);
            } else if (result.retryable() && row.getAttempts() < row.getMaxAttempts()) {
                row.setStatus(DeliveryStatus.PENDING);
                row.setNextAttemptAt(now.plus(backoff(row, retryIntervalMinutes(row))));
                row.setErrorMessage(truncate(result.error()));
            } else {
                row.setStatus(DeliveryStatus.FAILED);
                row.setErrorMessage(truncate(result.error()));
                row.setBodyEncrypted(null);
            }
            if (row.getStatus().isFinal() && row.getBatchId() != null) {
                batches.recordOutcome(row.getBatchId(),
                        row.getStatus() == DeliveryStatus.SENT ? 1 : 0,
                        row.getStatus() == DeliveryStatus.FAILED ? 1 : 0, 0, now);
            }
            return row;
        });

        if (saved == null) {
            return;
        }
        if (saved.getStatus() == DeliveryStatus.SENT && saved.getChannel() == AlertChannel.REALTIME) {
            inbox.push(saved);
        }
        if (saved.getStatus() == DeliveryStatus.FAILED) {
            log.warn("[BulkAlerts] {} to {} failed permanently after {} attempt(s): {}", saved.getChannel(),
                    mask(saved), saved.getAttempts(), saved.getErrorMessage());
        }
    }

    /** The alert's retry_interval_min, or 5 minutes for rows without an alert. */
    private int retryIntervalMinutes(BulkAlertLog row) {
        return row.getAlertId() == null ? 5
                : alerts.findById(row.getAlertId()).map(a -> a.getRetryIntervalMin()).orElse(5);
    }

    /** retry interval x 2^(attempt-1), capped at 6 hours: e.g. 5, 10, 20, 40 minutes. */
    private static Duration backoff(BulkAlertLog row, int baseMinutes) {
        Duration delay = Duration.ofMinutes(baseMinutes * (1L << Math.min(row.getAttempts() - 1, 10)));
        return delay.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : delay;
    }

    private static String mask(BulkAlertLog row) {
        return row.getChannel() == AlertChannel.SMS ? ContactNormalizer.maskPhone(row.getRecipient()) : row.getRecipient();
    }

    private static String truncate(String value) {
        return truncate(value, MAX_TEXT);
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
