package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.DeliveryStatus;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlert;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertLog;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertType;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertOptoutRepository;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertRecipient;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertTenantProvider;
import com.ikonex.ibs_api.bulkalerts.core.support.ContactNormalizer;
import com.ikonex.ibs_api.bulkalerts.core.support.SecretCipher;
import com.ikonex.ibs_api.bulkalerts.core.support.TemplateRenderer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Builds the log rows (one per channel) for one recipient of one alert.
 * Pure composition: it decides PENDING vs SKIPPED and renders content, but does
 * not persist; persistence is AlertQueueWriter's job.
 */
@Component
@RequiredArgsConstructor
public class MessageComposer {

    private static final int MAX_KEY_LENGTH = 160;

    private final TemplateRenderer renderer;
    private final ContactNormalizer contacts;
    private final SetupResolver setupResolver;
    private final SecretCipher cipher;
    private final BulkAlertOptoutRepository optouts;
    private final AlertTenantProvider tenants;

    /** Everything needed to compose messages for one alert run. */
    public record Context(
            BulkAlert alert,
            BulkAlertType type,
            String tenantId,
            Map<String, String> sharedVariables,
            Set<String> sensitiveKeys,
            String idempotencyBase,
            Long batchId,
            String referenceType,
            String referenceId) {
    }

    /** Placeholder values common to a tenant: {{tenantName}}, support details and host extras. */
    public Map<String, String> tenantVariables(String tenantId) {
        AlertTenantProvider.TenantProfile profile = tenants.profile(tenantId);
        Map<String, String> vars = new LinkedHashMap<>(profile.variables());
        if (profile.name() != null) {
            vars.put("tenantName", profile.name());
        }
        return vars;
    }

    public List<BulkAlertLog> compose(Context ctx, AlertRecipient recipient) {
        List<BulkAlertLog> rows = new ArrayList<>();
        Map<String, String> values = mergedValues(ctx, recipient);
        for (AlertChannel channel : ctx.alert().enabledChannels()) {
            rows.add(composeFor(channel, ctx, recipient, values));
        }
        return rows;
    }

    private BulkAlertLog composeFor(AlertChannel channel, Context ctx, AlertRecipient recipient, Map<String, String> values) {
        BulkAlert alert = ctx.alert();
        BulkAlertLog row = baseRow(ctx, channel, recipient);

        Optional<String> address = addressFor(channel, recipient);
        if (address.isEmpty()) {
            return skip(row, rawAddress(channel, recipient), missingContactReason(channel));
        }
        row.setRecipient(address.get());

        if (ctx.type().isMarketing() && channel.requiresSetup() && ctx.tenantId() != null
                && optouts.existsByTenantIdAndChannelAndRecipient(ctx.tenantId(), channel, address.get())) {
            return skip(row, address.get(), "Recipient opted out of marketing messages.");
        }

        if (channel.requiresSetup()) {
            Optional<SetupResolver.Resolved> setup = setupResolver.resolve(ctx.tenantId(), channel, alert.setupIdFor(channel));
            if (setup.isEmpty()) {
                return skip(row, address.get(), SetupResolver.noSetupReason(ctx.tenantId(), channel));
            }
            row.setSetupId(setup.get().setup().getIdxno());
            row.setProvider(setup.get().setup().getProvider());
        }

        fillContent(row, channel, alert, values, ctx.sensitiveKeys());
        row.setIdempotencyKey(idempotencyKey(ctx.idempotencyBase(), address.get()));
        return row;
    }

    private void fillContent(BulkAlertLog row, AlertChannel channel, BulkAlert alert,
                             Map<String, String> values, Set<String> sensitive) {
        String subjectTemplate = switch (channel) {
            case SMS -> null;
            case EMAIL -> alert.getEmailSubject();
            case REALTIME -> alert.getRealtimeTitle();
        };
        String bodyTemplate = switch (channel) {
            case SMS -> alert.getSmsMessage();
            case EMAIL -> alert.getEmailBody();
            case REALTIME -> alert.getRealtimeMessage();
        };
        boolean html = channel == AlertChannel.EMAIL;

        row.setSubject(truncate(renderer.render(subjectTemplate, values, false, sensitive), 255));
        row.setMessage(renderer.render(bodyTemplate, values, html, sensitive));

        boolean usesSecret = !sensitive.isEmpty()
                && !Collections.disjoint(renderer.placeholdersIn(subjectTemplate, bodyTemplate), sensitive);
        if (usesSecret) {
            // Real content travels encrypted until sent; the readable copy stays masked.
            String realSubject = renderer.render(subjectTemplate, values, false);
            String realBody = renderer.render(bodyTemplate, values, html);
            row.setBodyEncrypted(cipher.encrypt(realSubject == null ? realBody : realSubject + "\u0000" + realBody));
        }
    }

    private Map<String, String> mergedValues(Context ctx, AlertRecipient recipient) {
        Map<String, String> values = new HashMap<>(tenantVariables(ctx.tenantId()));
        values.putAll(ctx.sharedVariables());
        if (recipient.name() != null) {
            values.putIfAbsent("recipientName", recipient.name());
            values.putIfAbsent("customerName", recipient.name());
        }
        if (recipient.phone() != null) {
            values.putIfAbsent("recipientPhone", recipient.phone());
        }
        if (recipient.email() != null) {
            values.putIfAbsent("recipientEmail", recipient.email());
        }
        values.putAll(recipient.variables());
        return values;
    }

    private BulkAlertLog baseRow(Context ctx, AlertChannel channel, AlertRecipient recipient) {
        BulkAlertLog row = new BulkAlertLog();
        row.setTenantId(ctx.tenantId());
        row.setAlertId(ctx.alert().getIdxno());
        row.setBatchId(ctx.batchId());
        row.setAlertTypeCode(ctx.type().getCode());
        row.setChannel(channel);
        row.setRecipientName(truncate(recipient.name(), 150));
        row.setRecipientUserRef(truncate(recipient.userRef(), 100));
        row.setMaxAttempts(ctx.alert().getMaxAttempts());
        row.setReferenceType(ctx.referenceType());
        row.setReferenceId(ctx.referenceId());
        row.setStatus(DeliveryStatus.PENDING);
        return row;
    }

    private Optional<String> addressFor(AlertChannel channel, AlertRecipient recipient) {
        return switch (channel) {
            case SMS -> contacts.phone(recipient.phone());
            case EMAIL -> contacts.email(recipient.email());
            case REALTIME -> Optional.ofNullable(recipient.userRef()).filter(s -> !s.isBlank());
        };
    }

    private static String rawAddress(AlertChannel channel, AlertRecipient recipient) {
        String raw = switch (channel) {
            case SMS -> recipient.phone();
            case EMAIL -> recipient.email();
            case REALTIME -> recipient.userRef();
        };
        return raw == null || raw.isBlank() ? "(none)" : truncate(raw, 150);
    }

    private static String missingContactReason(AlertChannel channel) {
        return switch (channel) {
            case SMS -> "No valid phone number on record.";
            case EMAIL -> "No valid email address on record.";
            case REALTIME -> "Recipient has no user account for in-app notifications.";
        };
    }

    private static BulkAlertLog skip(BulkAlertLog row, String recipient, String reason) {
        row.setRecipient(recipient);
        row.setStatus(DeliveryStatus.SKIPPED);
        row.setErrorMessage(reason);
        // No idempotency key: once the cause is fixed, a re-trigger may send.
        row.setIdempotencyKey(null);
        return row;
    }

    /** Stable per-recipient key; hashed when too long for the column. */
    static String idempotencyKey(String base, String address) {
        if (base == null || base.isBlank()) {
            return null;
        }
        String key = base + "|" + address;
        if (key.length() <= MAX_KEY_LENGTH) {
            return key;
        }
        String hash = DigestUtils.md5DigestAsHex(key.getBytes(StandardCharsets.UTF_8));
        return base.substring(0, Math.min(base.length(), MAX_KEY_LENGTH - hash.length() - 1)) + "#" + hash;
    }

    static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
