package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlert;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertLog;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertType;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertRepository;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertEvent;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertRecipient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Entry point for every triggered alert (events, watchers, daily scans, the
 * trigger API). Finds the alert to use (tenant's own, else the platform
 * default), picks the recipients, and queues one message per channel.
 * <p>
 * Never throws for business reasons: an unconfigured trigger, a missing
 * contact or a missing setup is reported in the result and in the logs,
 * so callers such as payment callbacks can fire-and-forget safely.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertDispatcher {

    public static final String FIXED_LIST = "FIXED_LIST";
    private static final Pattern LIST_SEPARATORS = Pattern.compile("[,;\\n]+");

    private final AlertTypeService types;
    private final BulkAlertRepository alerts;
    private final MessageComposer composer;
    private final AlertQueueWriter writer;

    public enum Status { QUEUED, NOT_CONFIGURED, NO_RECIPIENTS, UNKNOWN_TYPE, FAILED }

    public record Result(Status status, String alertNo, boolean platformTemplate,
                         AlertQueueWriter.Outcome outcome, String detail) {

        static Result of(Status status, String detail) {
            return new Result(status, null, false, AlertQueueWriter.Outcome.NONE, detail);
        }
    }

    public Result dispatch(AlertEvent event) {
        try {
            return doDispatch(event);
        } catch (Exception e) {
            log.error("[BulkAlerts] Dispatch of {} for tenant {} (ref {}:{}) failed",
                    event.typeCode(), event.tenantId(), event.referenceType(), event.referenceId(), e);
            return Result.of(Status.FAILED, "Unexpected error: " + e.getMessage());
        }
    }

    private Result doDispatch(AlertEvent event) {
        Optional<BulkAlertType> type = types.find(event.typeCode()).filter(BulkAlertType::isActive);
        if (type.isEmpty()) {
            log.warn("[BulkAlerts] Ignoring event with unknown or disabled type {}", event.typeCode());
            return Result.of(Status.UNKNOWN_TYPE, "Unknown or disabled alert type " + event.typeCode());
        }

        Optional<BulkAlert> resolved = resolveAlert(event.tenantId(), type.get().getCode(), event.daysBefore());
        if (resolved.isEmpty()) {
            log.debug("[BulkAlerts] No active {} alert for tenant {} or platform; nothing sent.",
                    event.typeCode(), event.tenantId());
            return Result.of(Status.NOT_CONFIGURED,
                    "No active " + event.typeCode() + " alert for this company or the platform.");
        }
        BulkAlert alert = resolved.get();

        List<AlertRecipient> recipients = recipientsFor(alert, event);
        if (recipients.isEmpty()) {
            log.info("[BulkAlerts] {} ({}) has no recipient for target {} (ref {}:{}).",
                    alert.getAlertNo(), event.typeCode(), alert.getRecipientTarget(),
                    event.referenceType(), event.referenceId());
            return new Result(Status.NO_RECIPIENTS, alert.getAlertNo(), alert.isPlatform(),
                    AlertQueueWriter.Outcome.NONE, "No recipient for target " + alert.getRecipientTarget());
        }

        MessageComposer.Context ctx = new MessageComposer.Context(alert, type.get(), event.tenantId(),
                event.variables(), event.sensitiveKeys(), event.idempotencyKey(), null,
                event.referenceType(), event.referenceId());

        List<BulkAlertLog> rows = new ArrayList<>();
        recipients.forEach(r -> rows.addAll(composer.compose(ctx, r)));
        AlertQueueWriter.Outcome outcome = writer.write(rows);

        log.info("[BulkAlerts] {} via {}{} for tenant {} (ref {}:{}): queued={} skipped={} duplicates={}",
                event.typeCode(), alert.getAlertNo(), alert.isPlatform() ? " (platform template)" : "",
                event.tenantId(), event.referenceType(), event.referenceId(),
                outcome.queued(), outcome.skipped(), outcome.duplicates());
        return new Result(Status.QUEUED, alert.getAlertNo(), alert.isPlatform(), outcome, null);
    }

    /** Tenant's own active alert first, then the platform default. */
    public Optional<BulkAlert> resolveAlert(String tenantId, String typeCode, Integer daysBefore) {
        if (tenantId != null) {
            Optional<BulkAlert> own = alerts.findActive(tenantId, typeCode, daysBefore);
            if (own.isPresent()) {
                return own;
            }
        }
        return alerts.findActive(null, typeCode, daysBefore);
    }

    private List<AlertRecipient> recipientsFor(BulkAlert alert, AlertEvent event) {
        List<AlertRecipient> recipients = new ArrayList<>();
        if (!FIXED_LIST.equals(alert.getRecipientTarget())) {
            recipients.addAll(event.recipientsFor(alert.getRecipientTarget()));
        }
        recipients.addAll(parseExtraRecipients(alert.getExtraRecipients()));
        return recipients;
    }

    /** "ops@bedak.co.ke, 0712345678" -> one email recipient and one phone recipient. */
    public static List<AlertRecipient> parseExtraRecipients(String csv) {
        List<AlertRecipient> list = new ArrayList<>();
        if (csv == null || csv.isBlank()) {
            return list;
        }
        for (String item : LIST_SEPARATORS.split(csv)) {
            String value = item.trim();
            if (value.isEmpty()) continue;
            list.add(value.contains("@") ? AlertRecipient.emailOnly(value) : AlertRecipient.phoneOnly(null, value));
        }
        return list;
    }
}
