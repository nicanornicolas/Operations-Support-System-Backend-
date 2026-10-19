package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.config.AlertTaskRunner;
import com.ikonex.ibs_api.bulkalerts.core.config.BulkAlertProperties;
import com.ikonex.ibs_api.bulkalerts.core.domain.AlertStatus;
import com.ikonex.ibs_api.bulkalerts.core.domain.BatchStatus;
import com.ikonex.ibs_api.bulkalerts.core.domain.TriggerSource;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlert;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertBatch;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertLog;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertType;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertBatchRepository;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertRepository;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertRecipient;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.BatchResponse;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.BulkSendRequest;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.SendRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Sends manual campaigns (the wizard's Send step) and scheduled runs.
 * The batch is created and returned immediately; recipients are queued in the
 * background in chunks, and the DeliveryWorker sends them. The Send step polls
 * the batch for progress.
 */
@Slf4j
@Service
public class CampaignService {

    private static final String MANUAL = "MANUAL";
    private static final DateTimeFormatter BATCH_NO = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final BulkAlertRepository alerts;
    private final BulkAlertBatchRepository batches;
    private final AlertTypeService types;
    private final AlertValidator validator;
    private final AudienceService audiences;
    private final MessageComposer composer;
    private final AlertQueueWriter writer;
    private final TenantScope scope;
    private final AlertTaskRunner runner;
    private final BulkAlertProperties properties;
    private final TransactionTemplate tx;

    public CampaignService(BulkAlertRepository alerts, BulkAlertBatchRepository batches, AlertTypeService types,
                           AlertValidator validator, AudienceService audiences, MessageComposer composer,
                           AlertQueueWriter writer, TenantScope scope, AlertTaskRunner runner,
                           BulkAlertProperties properties, PlatformTransactionManager txManager) {
        this.alerts = alerts;
        this.batches = batches;
        this.types = types;
        this.validator = validator;
        this.audiences = audiences;
        this.composer = composer;
        this.writer = writer;
        this.scope = scope;
        this.runner = runner;
        this.properties = properties;
        this.tx = new TransactionTemplate(txManager);
    }

    /** "Send now" to the audience saved on the campaign. */
    public BatchResponse sendNow(Long alertId) {
        return sendNow(alertId, null);
    }

    /**
     * "Send now" from the wizard. When the request names recipients (emails/phones)
     * or an audience, those are used for this send only and are not saved on the
     * campaign, so the same template can go to different people each time.
     */
    public BatchResponse sendNow(Long alertId, SendRequest request) {
        BulkAlert alert = alerts.findById(alertId).orElseThrow(() -> BulkAlertException.notFound("Alert", alertId));
        scope.assertCanModify(alert.getTenantId());
        if (!MANUAL.equals(alert.getAlertTypeCode())) {
            throw BulkAlertException.badRequest("Only campaigns (MANUAL alerts) can be sent on demand; "
                    + alert.getAlertTypeCode() + " alerts send when their event happens.");
        }
        if (alert.getStatus() == AlertStatus.ARCHIVED || alert.getStatus() == AlertStatus.PAUSED) {
            throw BulkAlertException.conflict("This campaign is " + alert.getStatus().name().toLowerCase()
                    + ". Activate it before sending.");
        }
        return start(alert, TriggerSource.MANUAL, scope.username(), audienceFor(request));
    }

    /**
     * One-step bulk send: message and recipients in one request, no saved campaign.
     * The message is kept in the delivery log (with the batch), so history is complete.
     */
    public BatchResponse sendDirect(BulkSendRequest request) {
        String tenant = scope.writeTenant(request.tenantId());
        if (tenant == null) {
            throw BulkAlertException.badRequest("Choose the company the message is sent as (tenantId). "
                    + "It uses that company's SMS/email setup, or the Ikonex default if it has none.");
        }
        Audience audience = audienceFor(request.recipients());
        if (audience == null) {
            throw BulkAlertException.badRequest("Add recipients: emails and/or phones, or an audienceType.");
        }

        BulkAlert message = new BulkAlert();          // not saved; only carries the content
        message.setTenantId(tenant);
        message.setAlertTypeCode(MANUAL);
        message.setAlertName("Direct send");
        message.setSmsEnabled(request.hasText(request.smsMessage()));
        message.setSmsMessage(request.smsMessage());
        message.setEmailEnabled(request.hasText(request.emailSubject()) || request.hasText(request.emailBody()));
        message.setEmailSubject(request.emailSubject());
        message.setEmailBody(request.emailBody());
        message.setRealtimeEnabled(request.hasText(request.realtimeMessage()));
        message.setRealtimeTitle(request.realtimeTitle());
        message.setRealtimeMessage(request.realtimeMessage());
        message.setSmsSetupId(request.smsSetupId());
        message.setEmailSetupId(request.emailSetupId());

        return start(message, TriggerSource.MANUAL, scope.username(), audience);
    }

    /** The audience for one send, or null to use the campaign's saved audience. */
    private static Audience audienceFor(SendRequest request) {
        if (request == null) {
            return null;
        }
        if (request.hasList()) {
            Map<String, Object> filter = new HashMap<>();
            if (request.emails() != null) filter.put("emails", request.emails());
            if (request.phones() != null) filter.put("phones", request.phones());
            return new Audience("CUSTOM_LIST", filter);
        }
        if (request.hasAudience()) {
            return new Audience(request.audienceType().trim().toUpperCase(Locale.ROOT),
                    request.filter() == null ? Map.of() : request.filter());
        }
        return null;
    }

    /** Audience chosen at send time (not stored on the campaign). */
    private record Audience(String type, Map<String, Object> filter) {
    }

    /** Called by the scheduler for due scheduled campaigns (no user session). */
    public BatchResponse runScheduled(BulkAlert alert) {
        return start(alert, TriggerSource.SCHEDULER, "scheduler", null);
    }

    private BatchResponse start(BulkAlert alert, TriggerSource source, String user, Audience override) {
        if (alert.isPlatform()) {
            throw BulkAlertException.badRequest("Campaigns must belong to a company.");
        }
        BulkAlertType type = types.require(alert.getAlertTypeCode());
        validator.validateForActivation(alert, type, override != null);

        List<AlertRecipient> recipients = new ArrayList<>();
        if (override != null) {
            recipients.addAll(audiences.resolveForSend(alert.getTenantId(), override.type(), override.filter()));
        } else if (!AlertDispatcher.FIXED_LIST.equals(alert.getRecipientTarget())) {
            recipients.addAll(audiences.resolveForSend(alert.getTenantId(), alert.getAudienceType(), alert.getAudienceFilter()));
        }
        recipients.addAll(AlertDispatcher.parseExtraRecipients(alert.getExtraRecipients()));
        if (recipients.isEmpty()) {
            throw BulkAlertException.badRequest(override != null
                    ? "No valid recipients in this send. Check the emails/phones or the audience."
                    : "The selected audience has no recipients.");
        }

        int channels = alert.enabledChannels().size();
        BulkAlertBatch batch = tx.execute(status -> {
            BulkAlertBatch b = new BulkAlertBatch();
            b.setTenantId(alert.getTenantId());
            b.setAlertId(alert.getIdxno());
            b.setBatchNo("B" + LocalDateTime.now().format(BATCH_NO) + "-" + (alert.getIdxno() == null ? "D" : alert.getIdxno())
                    + "-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase());
            b.setTriggerSource(source);
            b.setTotalRecipients(recipients.size() * channels);
            b.setStatus(BatchStatus.QUEUED);
            b.setCreatedBy(user);
            BulkAlertBatch saved = batches.save(b);

            if (alert.getIdxno() != null) {             // saved campaign (not a direct send)
                BulkAlert fresh = alerts.findById(alert.getIdxno()).orElseThrow();
                if (fresh.getStatus() == AlertStatus.DRAFT) {
                    fresh.setStatus(AlertStatus.ACTIVE);
                    fresh.setApprovedBy(user);
                    fresh.setApprovedAt(LocalDateTime.now());
                }
                fresh.setLastRunAt(LocalDateTime.now());
                alerts.save(fresh);
            }
            return saved;
        });

        Long batchId = batch.getIdxno();
        runner.run("queue campaign batch " + batch.getBatchNo(), () -> queue(alert, type, batchId, recipients));
        log.info("[BulkAlerts] {} started {} batch {} for {}: {} recipient(s) x {} channel(s)",
                user, alert.getIdxno() == null ? "direct send" : "campaign " + alert.getAlertNo(), batch.getBatchNo(), alert.getTenantId(), recipients.size(), channels);
        return BatchResponse.of(batch);
    }

    /** Background: writes all rows in chunks, then records skipped/duplicate counts on the batch. */
    private void queue(BulkAlert alert, BulkAlertType type, Long batchId, List<AlertRecipient> recipients) {
        tx.executeWithoutResult(s -> batches.findById(batchId).ifPresent(b -> {
            b.setStatus(BatchStatus.PROCESSING);
            b.setStartedAt(LocalDateTime.now());
        }));

        MessageComposer.Context ctx = new MessageComposer.Context(alert, type, alert.getTenantId(), Map.of(),
                Set.of(), "BATCH:" + batchId, batchId, "BATCH", String.valueOf(batchId));

        int chunkSize = Math.max(1, properties.getCampaign().getChunkSize());
        Set<String> seen = new HashSet<>();
        List<BulkAlertLog> chunk = new ArrayList<>(chunkSize);
        AlertQueueWriter.Outcome total = AlertQueueWriter.Outcome.NONE;
        int inBatchDuplicates = 0;

        for (AlertRecipient recipient : recipients) {
            for (BulkAlertLog row : composer.compose(ctx, recipient)) {
                // Same person listed twice in the audience: send once.
                if (row.getIdempotencyKey() != null && !seen.add(row.getChannel() + "|" + row.getIdempotencyKey())) {
                    inBatchDuplicates++;
                    continue;
                }
                chunk.add(row);
                if (chunk.size() >= chunkSize) {
                    total = total.plus(writer.writeChunk(chunk));
                    chunk = new ArrayList<>(chunkSize);
                }
            }
        }
        total = total.plus(writer.writeChunk(chunk));

        int notQueued = total.skipped() + total.duplicates() + inBatchDuplicates;
        LocalDateTime now = LocalDateTime.now();
        tx.executeWithoutResult(s -> batches.recordOutcome(batchId, 0, 0, notQueued, now));
        log.info("[BulkAlerts] Batch {} queued={} skipped={} duplicates={}", batchId,
                total.queued(), total.skipped(), total.duplicates() + inBatchDuplicates);
    }
}
