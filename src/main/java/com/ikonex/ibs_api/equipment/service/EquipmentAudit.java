package com.ikonex.ibs_api.equipment.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure audit logic for asset writes: the field-level diff and its change types.
 * No I/O, so the history rules are unit-testable without a database.
 */
public final class EquipmentAudit {

    public static final String CREATE = "CREATE";
    public static final String DATA_QUALITY_CORRECTION = "DATA_QUALITY_CORRECTION";
    public static final String FINANCIAL_CHANGE = "FINANCIAL_CHANGE";
    public static final String ASSIGNMENT_CHANGE = "ASSIGNMENT_CHANGE";
    public static final String STATUS_CHANGE = "STATUS_CHANGE";
    public static final String UPDATE = "UPDATE";

    /** Precedence order for the primary action. */
    private static final List<String> PRECEDENCE =
            List.of(DATA_QUALITY_CORRECTION, FINANCIAL_CHANGE, ASSIGNMENT_CHANGE, STATUS_CHANGE, UPDATE);

    private static final Set<String> FINANCIAL_FIELDS = Set.of("costPrice", "paidSoFar");
    private static final Set<String> ASSIGNMENT_FIELDS = Set.of("assignedToUserIdxno", "linkedNetworkDeviceId",
            "linkedNetworkRouterIdxno", "linkedCustomerDeviceId", "companyId", "stationId");

    private EquipmentAudit() {
    }

    /** The persisted, audited state of one asset. Strings are trimmed; money is scale 2. */
    public record AssetState(
            String assetTag,
            String type,
            String model,
            String serialNumber,
            BigDecimal costPrice,
            BigDecimal paidSoFar,
            String status,
            LocalDate acquiredAt,
            String companyId,
            String stationId,
            Long assignedToUserIdxno,
            Long linkedNetworkDeviceId,
            Long linkedNetworkRouterIdxno,
            Long linkedCustomerDeviceId,
            String dataQuality,
            LocalDateTime installedAt) {

        /** Audited fields in API names, values in their JSON form (money as scale-2 strings). */
        Map<String, Object> auditedFields() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("assetTag", assetTag);
            m.put("type", type);
            m.put("model", model);
            m.put("serialNumber", serialNumber);
            m.put("costPrice", money(costPrice));
            m.put("paidSoFar", money(paidSoFar));
            m.put("status", status);
            m.put("acquiredAt", acquiredAt == null ? null : acquiredAt.toString());
            m.put("companyId", companyId);
            m.put("stationId", stationId);
            m.put("assignedToUserIdxno", assignedToUserIdxno);
            m.put("linkedNetworkDeviceId", linkedNetworkDeviceId);
            m.put("linkedNetworkRouterIdxno", linkedNetworkRouterIdxno);
            m.put("linkedCustomerDeviceId", linkedCustomerDeviceId);
            m.put("dataQuality", dataQuality);
            return m;
        }
    }

    /** {@code {field: {from, to}}} for every audited field whose value differs. Ordered, never null. */
    public static Map<String, Map<String, Object>> diff(AssetState before, AssetState after) {
        Map<String, Object> from = before == null ? new LinkedHashMap<>() : before.auditedFields();
        Map<String, Map<String, Object>> changes = new LinkedHashMap<>();
        after.auditedFields().forEach((field, to) -> {
            Object old = from.get(field);
            if (!Objects.equals(old, to)) {
                Map<String, Object> pair = new LinkedHashMap<>();
                pair.put("from", old);
                pair.put("to", to);
                changes.put(field, pair);
            }
        });
        return changes;
    }

    /** Every category the diff touches, in precedence order. Empty for an empty diff. */
    public static List<String> changeTypes(Map<String, Map<String, Object>> diff) {
        List<String> types = new ArrayList<>();
        if (diff.isEmpty()) {
            return types;
        }
        Map<String, Object> dq = diff.get("dataQuality");
        boolean correction = dq != null && EquipmentDataQuality.VERIFIED.equals(dq.get("to"));
        boolean financial = diff.keySet().stream().anyMatch(FINANCIAL_FIELDS::contains);
        boolean assignment = diff.keySet().stream().anyMatch(ASSIGNMENT_FIELDS::contains);
        boolean status = diff.containsKey("status");
        boolean other = diff.keySet().stream().anyMatch(f -> !FINANCIAL_FIELDS.contains(f)
                && !ASSIGNMENT_FIELDS.contains(f) && !"status".equals(f)
                && !(correction && ("dataQuality".equals(f) || "serialNumber".equals(f) || "assetTag".equals(f))));
        if (correction) types.add(DATA_QUALITY_CORRECTION);
        if (financial) types.add(FINANCIAL_CHANGE);
        if (assignment) types.add(ASSIGNMENT_CHANGE);
        if (status) types.add(STATUS_CHANGE);
        if (other) types.add(UPDATE);
        return types;
    }

    public static String primaryAction(List<String> changeTypes) {
        return PRECEDENCE.stream().filter(changeTypes::contains).findFirst().orElse(UPDATE);
    }

    static String money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
