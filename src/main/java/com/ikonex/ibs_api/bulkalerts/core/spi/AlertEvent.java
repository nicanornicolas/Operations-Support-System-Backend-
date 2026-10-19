package com.ikonex.ibs_api.bulkalerts.core.spi;

import com.ikonex.ibs_api.bulkalerts.core.domain.TriggerSource;

import java.util.*;

/**
 * Something happened in the host system that may need an alert.
 * Adapters build one of these from the source record and hand it to
 * AlertDispatcher, which finds the right template (tenant first, platform
 * fallback) and queues the messages.
 *
 * @param typeCode            trigger type, e.g. HOTSPOT_PURCHASE
 * @param tenantId            tenant that owns the source record (decides template and sender)
 * @param recipientsByTarget  recipients per target code (CUSTOMER, PAYER, ...); the
 *                            alert's recipient_target picks which list is used
 * @param variables           placeholder values shared by all recipients
 * @param daysBefore          reminder offset for day-based triggers, else null
 * @param referenceType       source record type, e.g. HOTSPOT_SESSION
 * @param referenceId         source record id
 * @param idempotencyKey      stable key; the same key never sends twice on a channel
 * @param sensitiveKeys       placeholders masked in the stored log (e.g. otp)
 */
public record AlertEvent(
        String typeCode,
        String tenantId,
        Map<String, List<AlertRecipient>> recipientsByTarget,
        Map<String, String> variables,
        Integer daysBefore,
        String referenceType,
        String referenceId,
        String idempotencyKey,
        Set<String> sensitiveKeys,
        TriggerSource source) {

    public AlertEvent {
        Objects.requireNonNull(typeCode, "typeCode");
        recipientsByTarget = recipientsByTarget == null ? Map.of() : Map.copyOf(recipientsByTarget);
        variables = variables == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(variables));
        sensitiveKeys = sensitiveKeys == null ? Set.of() : Set.copyOf(sensitiveKeys);
        source = source == null ? TriggerSource.EVENT : source;
    }

    public List<AlertRecipient> recipientsFor(String target) {
        return recipientsByTarget.getOrDefault(target, List.of());
    }

    public static Builder builder(String typeCode) {
        return new Builder(typeCode);
    }

    /** Fluent builder so adapters stay readable. Null variable values are ignored. */
    public static final class Builder {
        private final String typeCode;
        private String tenantId;
        private final Map<String, List<AlertRecipient>> recipients = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();
        private Integer daysBefore;
        private String referenceType;
        private String referenceId;
        private String idempotencyKey;
        private final Set<String> sensitiveKeys = new HashSet<>();
        private TriggerSource source = TriggerSource.EVENT;

        private Builder(String typeCode) {
            this.typeCode = typeCode;
        }

        public Builder tenant(String tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder recipient(String target, AlertRecipient recipient) {
            if (recipient != null) {
                recipients.computeIfAbsent(target, t -> new ArrayList<>()).add(recipient);
            }
            return this;
        }

        public Builder recipients(String target, Collection<AlertRecipient> list) {
            if (list != null) {
                list.forEach(r -> recipient(target, r));
            }
            return this;
        }

        public Builder variable(String key, Object value) {
            if (key != null && value != null) {
                variables.put(key, String.valueOf(value));
            }
            return this;
        }

        public Builder sensitive(String key, Object value) {
            variable(key, value);
            sensitiveKeys.add(key);
            return this;
        }

        public Builder daysBefore(Integer daysBefore) {
            this.daysBefore = daysBefore;
            return this;
        }

        public Builder reference(String type, Object id) {
            this.referenceType = type;
            this.referenceId = id == null ? null : String.valueOf(id);
            return this;
        }

        public Builder idempotencyKey(String key) {
            this.idempotencyKey = key;
            return this;
        }

        public Builder source(TriggerSource source) {
            this.source = source;
            return this;
        }

        public AlertEvent build() {
            return new AlertEvent(typeCode, tenantId, recipients, variables, daysBefore,
                    referenceType, referenceId, idempotencyKey, sensitiveKeys, source);
        }
    }
}
