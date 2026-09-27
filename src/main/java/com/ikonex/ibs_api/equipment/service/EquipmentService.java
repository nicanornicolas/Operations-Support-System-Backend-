package com.ikonex.ibs_api.equipment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.equipment.dto.AssetItemResponse;
import com.ikonex.ibs_api.equipment.dto.CreateEquipmentRequest;
import com.ikonex.ibs_api.equipment.dto.EquipmentHistoryResponse;
import com.ikonex.ibs_api.equipment.dto.EquipmentKpis;
import com.ikonex.ibs_api.equipment.dto.EquipmentListResponse;
import com.ikonex.ibs_api.equipment.dto.PatchEquipmentRequest;
import com.ikonex.ibs_api.equipment.service.EquipmentAudit.AssetState;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Equipment asset register (BACKEND_API_CONCERNS #11, #20).
 * <p>
 * Tenant scope: every read and write is limited to rows whose company_id equals the
 * caller's effective company scope ({@link ScopedQueryService#resolveEffectiveCompanyScope}).
 * An unscoped SYSADMIN (no tenant selected) sees every row, including rows with no
 * company. A row outside the scope answers 404, never 403, so ids do not leak.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EquipmentService {

    static final Set<String> TYPES = Set.of("ROUTER", "SWITCH", "CPE_MODEM", "ONU", "ANTENNA", "SMART_TV", "WIFI_AP", "CABLE");
    static final Set<String> STATUSES = Set.of("IN_STOCK", "INSTALLED", "RETURNED", "DAMAGED", "SOLD", "RMA");
    static final Set<String> CLEARABLE_FIELDS = Set.of("model", "serialNumber", "acquiredAt", "stationId",
            "assignedToUserIdxno", "linkedNetworkDeviceId", "linkedNetworkRouterIdxno", "linkedCustomerDeviceId",
            "companyId");

    private static final String SELECT_ASSET = """
            SELECT ai.asset_id, ai.asset_tag, ai.asset_type::text AS asset_type, ai.model, ai.serial_number,
                   ai.status::text AS status, ai.cost_price, ai.paid_so_far, ai.created_at, ai.updated_at,
                   ai.acquired_at, ai.company_id, ai.station_id, ai.assigned_to_user_idxno,
                   ai.linked_network_device_id, ai.linked_network_router_idxno, ai.linked_customer_device_id,
                   ai.data_quality, ai.installed_at,
                   COALESCE(u.full_name, u.username) AS assigned_subscriber_name
            FROM asset_item ai
            LEFT JOIN users u ON u.idxno = ai.assigned_to_user_idxno
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ScopedQueryService scopedQueryService;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public EquipmentListResponse list(String status, String type, Pageable pageable, String search) {
        return list(status, type, null, pageable, search);
    }

    @Transactional(readOnly = true)
    public EquipmentListResponse list(String status, String type, String dataQuality, Pageable pageable, String search) {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        Filter filter = filter(scope, status, type, dataQuality, search);
        List<Object> params = new ArrayList<>(filter.params());
        params.add(pageable.getPageSize());
        params.add(pageable.getOffset());
        List<AssetItemResponse> rows = jdbcTemplate.query(SELECT_ASSET + filter.where()
                + " ORDER BY ai.created_at DESC, ai.asset_id DESC LIMIT ? OFFSET ?", this::mapAsset, params.toArray());
        EquipmentKpis kpis = kpis(filter);
        return EquipmentListResponse.builder()
                .kpis(kpis)
                .items(new PageImpl<>(rows, pageable, kpis.getTotalAssets()))
                .build();
    }

    @Transactional
    public AssetItemResponse create(CreateEquipmentRequest request) {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        String operator = operator();

        String companyId = trimToNull(request.getCompanyId());
        if (scope != null) {
            if (companyId != null && !companyId.equals(scope)) {
                throw new AccessDeniedException("Cannot create equipment for another company.");
            }
            companyId = scope;
        }
        String assetTag = requireText("assetTag", request.getAssetTag());
        String serial = trimToNull(request.getSerialNumber());
        BigDecimal cost = scale(request.getCostPrice());
        BigDecimal paid = scale(request.getPaidSoFar());
        requirePaidWithinCost(cost, paid);
        String status = normalizeStatus(request.getStatus());
        LocalDateTime now = BusinessTime.nowEat();

        AssetState state = new AssetState(assetTag, normalizeType(request.getType()), trimToNull(request.getModel()),
                serial, cost, paid, status, request.getAcquiredAt(), companyId, trimToNull(request.getStationId()),
                request.getAssignedToUserIdxno(), request.getLinkedNetworkDeviceId(),
                request.getLinkedNetworkRouterIdxno(), request.getLinkedCustomerDeviceId(),
                EquipmentDataQuality.resolve(serial, request.getDataQuality(), reason(request.getReason()), null, true),
                "INSTALLED".equals(status) ? now : null);

        requireReferencesInScope(scope, null, state);
        requireUnique("asset_tag", "assetTag", assetTag, null);
        requireUnique("serial_number", "serialNumber", serial, null);

        Long assetId;
        try {
            assetId = jdbcTemplate.queryForObject("""
                    INSERT INTO asset_item (
                        asset_tag, asset_type, model, serial_number, cost_price, paid_so_far, status,
                        acquired_at, company_id, station_id, assigned_to_user_idxno, linked_network_device_id,
                        linked_network_router_idxno, linked_customer_device_id, data_quality, installed_at,
                        created_at, updated_at
                    )
                    VALUES (?, CAST(? AS asset_item_type), ?, ?, ?, ?, CAST(? AS asset_item_status),
                            ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    RETURNING asset_id
                    """, Long.class, withTimestamps(stateParams(state), Timestamp.valueOf(now)));
        } catch (DuplicateKeyException ex) {
            throw new ApiException("Asset tag or serial number already exists", HttpStatus.CONFLICT);
        } catch (DataIntegrityViolationException ex) {
            throw invalidReference(ex);
        }
        Map<String, Map<String, Object>> changes = EquipmentAudit.diff(null, state);
        insertHistory(assetId, EquipmentAudit.CREATE, List.of(EquipmentAudit.CREATE), changes, operator,
                reason(request.getReason()));
        log.info("Equipment asset {} created by {} (company {})", assetId, operator, companyId);
        return getScoped(assetId, scope);
    }

    @Transactional
    public AssetItemResponse patch(Long assetId, PatchEquipmentRequest request) {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        String operator = operator();
        AssetState before = loadForUpdate(assetId, scope);

        Set<String> clear = clearFields(request);
        requireNotSetAndCleared(request, clear);
        if (clear.contains("companyId") && scope != null) {
            throw new AccessDeniedException("Only an unscoped SYSADMIN can clear companyId.");
        }
        String companyId = clear.contains("companyId") ? null : pick(trimProvided("companyId", request.getCompanyId()), before.companyId());
        if (scope != null && !Objects.equals(companyId, before.companyId())) {
            throw new AccessDeniedException("Cannot move equipment to another company.");
        }

        String assetTag = pick(trimProvided("assetTag", request.getAssetTag()), before.assetTag());
        String serial = clear.contains("serialNumber") ? null : pick(trimProvided("serialNumber", request.getSerialNumber()), before.serialNumber());
        BigDecimal cost = request.getCostPrice() == null ? before.costPrice() : scale(request.getCostPrice());
        BigDecimal paid = request.getPaidSoFar() == null ? before.paidSoFar() : scale(request.getPaidSoFar());
        if (request.getCostPrice() != null || request.getPaidSoFar() != null) {
            requirePaidWithinCost(cost, paid);
        }
        String status = request.getStatus() == null ? before.status() : normalizeStatus(request.getStatus());
        boolean serialChanged = !Objects.equals(serial, before.serialNumber());
        String reason = reason(request.getReason());
        LocalDateTime now = BusinessTime.nowEat();

        AssetState after = new AssetState(
                assetTag,
                request.getType() == null ? before.type() : normalizeType(request.getType()),
                clear.contains("model") ? null : pick(trimProvided("model", request.getModel()), before.model()),
                serial,
                cost,
                paid,
                status,
                clear.contains("acquiredAt") ? null : pick(request.getAcquiredAt(), before.acquiredAt()),
                companyId,
                clear.contains("stationId") ? null : pick(trimProvided("stationId", request.getStationId()), before.stationId()),
                clear.contains("assignedToUserIdxno") ? null : pick(request.getAssignedToUserIdxno(), before.assignedToUserIdxno()),
                clear.contains("linkedNetworkDeviceId") ? null : pick(request.getLinkedNetworkDeviceId(), before.linkedNetworkDeviceId()),
                clear.contains("linkedNetworkRouterIdxno") ? null : pick(request.getLinkedNetworkRouterIdxno(), before.linkedNetworkRouterIdxno()),
                clear.contains("linkedCustomerDeviceId") ? null : pick(request.getLinkedCustomerDeviceId(), before.linkedCustomerDeviceId()),
                EquipmentDataQuality.resolve(serial, request.getDataQuality(), reason, before.dataQuality(), serialChanged),
                "INSTALLED".equals(status) && !"INSTALLED".equals(before.status()) ? now : before.installedAt());

        Map<String, Map<String, Object>> changes = EquipmentAudit.diff(before, after);
        if (changes.isEmpty()) {
            return getScoped(assetId, scope);
        }
        requireReferencesInScope(scope, before, after);
        if (!Objects.equals(assetTag, before.assetTag())) {
            requireUnique("asset_tag", "assetTag", assetTag, assetId);
        }
        if (serial != null && !Objects.equals(serial, before.serialNumber())) {
            requireUnique("serial_number", "serialNumber", serial, assetId);
        }

        List<Object> params = new ArrayList<>(Arrays.asList(stateParams(after)));
        params.add(Timestamp.valueOf(now)); // updated_at
        params.add(assetId);
        try {
            jdbcTemplate.update("""
                    UPDATE asset_item
                       SET asset_tag = ?, asset_type = CAST(? AS asset_item_type), model = ?, serial_number = ?,
                           cost_price = ?, paid_so_far = ?, status = CAST(? AS asset_item_status), acquired_at = ?,
                           company_id = ?, station_id = ?, assigned_to_user_idxno = ?, linked_network_device_id = ?,
                           linked_network_router_idxno = ?, linked_customer_device_id = ?, data_quality = ?,
                           installed_at = ?, updated_at = ?
                     WHERE asset_id = ?
                    """, params.toArray());
        } catch (DuplicateKeyException ex) {
            throw new ApiException("Asset tag or serial number already exists", HttpStatus.CONFLICT);
        } catch (DataIntegrityViolationException ex) {
            throw invalidReference(ex);
        }
        List<String> types = EquipmentAudit.changeTypes(changes);
        insertHistory(assetId, EquipmentAudit.primaryAction(types), types, changes, operator, reason);
        log.info("Equipment asset {} patched by {}: {}", assetId, operator, types);
        return getScoped(assetId, scope);
    }

    @Transactional(readOnly = true)
    public AssetItemResponse get(Long assetId) {
        return getScoped(assetId, scopedQueryService.resolveEffectiveCompanyScope(null));
    }

    @Transactional(readOnly = true)
    public List<EquipmentHistoryResponse> history(Long assetId) {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        getScoped(assetId, scope); // 404 when outside the caller's scope
        return jdbcTemplate.query("""
                SELECT history_id, asset_id, action, status::text AS status, snapshot::text AS snapshot,
                       operator_username, change_types, changes::text AS changes, reason, created_at
                FROM asset_item_history
                WHERE asset_id = ?
                ORDER BY created_at ASC, history_id ASC
                """, (rs, rowNum) -> EquipmentHistoryResponse.builder()
                .historyId(rs.getLong("history_id"))
                .assetId(rs.getLong("asset_id"))
                .action(rs.getString("action"))
                .status(rs.getString("status"))
                .snapshot(rs.getString("snapshot"))
                .operator(rs.getString("operator_username"))
                .reason(rs.getString("reason"))
                .changeTypes(textArray(rs.getArray("change_types")))
                .changes(parseJson(rs.getString("changes")))
                .createdAt(ApiTime.fromEat(rs.getTimestamp("created_at")))
                .build(), assetId);
    }

    // ---------------------------------------------------------------- reads

    private AssetItemResponse getScoped(Long assetId, String scope) {
        List<Object> params = new ArrayList<>();
        params.add(assetId);
        String where = " WHERE ai.asset_id = ?";
        if (scope != null) {
            where += " AND ai.company_id = ?";
            params.add(scope);
        }
        return jdbcTemplate.query(SELECT_ASSET + where, this::mapAsset, params.toArray()).stream()
                .findFirst()
                .orElseThrow(() -> new ApiException("Asset not found", HttpStatus.NOT_FOUND));
    }

    private AssetState loadForUpdate(Long assetId, String scope) {
        List<Object> params = new ArrayList<>();
        params.add(assetId);
        String sql = """
                SELECT asset_tag, asset_type::text AS asset_type, model, serial_number, cost_price, paid_so_far,
                       status::text AS status, acquired_at, company_id, station_id, assigned_to_user_idxno,
                       linked_network_device_id, linked_network_router_idxno, linked_customer_device_id,
                       data_quality, installed_at
                FROM asset_item WHERE asset_id = ?""";
        if (scope != null) {
            sql += " AND company_id = ?";
            params.add(scope);
        }
        return jdbcTemplate.query(sql + " FOR UPDATE", (rs, rowNum) -> new AssetState(
                        rs.getString("asset_tag"),
                        rs.getString("asset_type"),
                        rs.getString("model"),
                        rs.getString("serial_number"),
                        scale(rs.getBigDecimal("cost_price")),
                        scale(rs.getBigDecimal("paid_so_far")),
                        rs.getString("status"),
                        rs.getObject("acquired_at", LocalDate.class),
                        rs.getString("company_id"),
                        rs.getString("station_id"),
                        longOrNull(rs, "assigned_to_user_idxno"),
                        longOrNull(rs, "linked_network_device_id"),
                        longOrNull(rs, "linked_network_router_idxno"),
                        longOrNull(rs, "linked_customer_device_id"),
                        rs.getString("data_quality"),
                        rs.getObject("installed_at", LocalDateTime.class)), params.toArray())
                .stream().findFirst()
                .orElseThrow(() -> new ApiException("Asset not found", HttpStatus.NOT_FOUND));
    }

    /** KPIs over exactly the list's WHERE clause (scope + filters), ignoring pagination. */
    private EquipmentKpis kpis(Filter filter) {
        Object[] args = filter.params().toArray();
        LocalDateTime monthStart = BusinessTime.nowEat().toLocalDate().withDayOfMonth(1).atStartOfDay();
        List<Object> totalsArgs = new ArrayList<>();
        totalsArgs.add(Timestamp.valueOf(monthStart));
        totalsArgs.addAll(filter.params());
        EquipmentKpis.EquipmentKpisBuilder builder = EquipmentKpis.builder();
        jdbcTemplate.query("""
                SELECT COUNT(*) AS total_assets,
                       COALESCE(SUM(ai.cost_price), 0) AS total_cost,
                       COALESCE(SUM(ai.paid_so_far), 0) AS total_paid,
                       COALESCE(SUM(GREATEST(ai.cost_price - ai.paid_so_far, 0)), 0) AS total_unpaid,
                       COUNT(*) FILTER (WHERE ai.status = 'INSTALLED' AND ai.installed_at >= ?) AS installed_this_month,
                       COUNT(*) FILTER (WHERE ai.status = 'DAMAGED') AS damaged,
                       COUNT(*) FILTER (WHERE ai.data_quality <> 'VERIFIED') AS needs_correction
                FROM asset_item ai
                """ + filter.where(), (RowCallbackHandler) rs -> builder
                .totalAssets(rs.getLong("total_assets"))
                .totalCost(scale(rs.getBigDecimal("total_cost")))
                .totalPaid(scale(rs.getBigDecimal("total_paid")))
                .totalUnpaid(scale(rs.getBigDecimal("total_unpaid")))
                .installedThisMonthCount(rs.getLong("installed_this_month"))
                .damagedCount(rs.getLong("damaged"))
                .needsCorrectionCount(rs.getLong("needs_correction")), totalsArgs.toArray());
        builder.byType(groupCounts("SELECT ai.asset_type::text, COUNT(*) FROM asset_item ai " + filter.where()
                + " GROUP BY 1 ORDER BY 1", args));
        builder.byStatus(groupCounts("SELECT ai.status::text, COUNT(*) FROM asset_item ai " + filter.where()
                + " GROUP BY 1 ORDER BY 1", args));
        EquipmentKpis kpis = builder.build();
        if (kpis.getTotalAssets() == null) {
            kpis.setTotalAssets(0L);
        }
        return kpis;
    }

    private AssetItemResponse mapAsset(ResultSet rs, int rowNum) throws SQLException {
        String status = rs.getString("status");
        String dataQuality = rs.getString("data_quality");
        BigDecimal cost = scale(rs.getBigDecimal("cost_price"));
        BigDecimal paid = scale(rs.getBigDecimal("paid_so_far"));
        return AssetItemResponse.builder()
                .id(rs.getLong("asset_id"))
                .name(rs.getString("asset_tag"))
                .assetTag(rs.getString("asset_tag"))
                .type(rs.getString("asset_type"))
                .model(rs.getString("model"))
                .serialNumber(rs.getString("serial_number"))
                .status(status)
                .costPrice(cost)
                .paidSoFar(paid)
                .unpaidBalance(cost.subtract(paid).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP))
                .createdAt(ApiTime.fromEat(rs.getTimestamp("created_at")))
                .updatedAt(ApiTime.fromEat(rs.getTimestamp("updated_at")))
                .installedAt(ApiTime.fromEat(rs.getTimestamp("installed_at")))
                .acquiredAt(rs.getObject("acquired_at", LocalDate.class))
                .assignedSubscriberName(rs.getString("assigned_subscriber_name"))
                .returned("RETURNED".equals(status))
                .damaged("DAMAGED".equals(status))
                .sold("SOLD".equals(status))
                .dataQuality(dataQuality)
                .needsCorrection(!EquipmentDataQuality.VERIFIED.equals(dataQuality))
                .companyId(rs.getString("company_id"))
                .stationId(rs.getString("station_id"))
                .assignedToUserIdxno(longOrNull(rs, "assigned_to_user_idxno"))
                .linkedNetworkDeviceId(longOrNull(rs, "linked_network_device_id"))
                .linkedNetworkRouterIdxno(longOrNull(rs, "linked_network_router_idxno"))
                .linkedCustomerDeviceId(longOrNull(rs, "linked_customer_device_id"))
                .build();
    }

    Filter filter(String scope, String status, String type, String dataQuality, String search) {
        List<String> clauses = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        if (scope != null) {
            clauses.add("ai.company_id = ?");
            params.add(scope);
        }
        if (status != null && !status.isBlank()) {
            clauses.add("ai.status = CAST(? AS asset_item_status)");
            params.add(normalizeStatus(status));
        }
        if (type != null && !type.isBlank()) {
            clauses.add("ai.asset_type = CAST(? AS asset_item_type)");
            params.add(normalizeType(type));
        }
        if (dataQuality != null && !dataQuality.isBlank()) {
            String dq = dataQuality.trim().toUpperCase(Locale.ROOT);
            if ("NEEDS_CORRECTION".equals(dq)) {
                clauses.add("ai.data_quality <> 'VERIFIED'");
            } else if (EquipmentDataQuality.VALUES.contains(dq)) {
                clauses.add("ai.data_quality = ?");
                params.add(dq);
            } else {
                throw new ApiException("Invalid dataQuality filter", HttpStatus.UNPROCESSABLE_ENTITY);
            }
        }
        if (search != null && !search.isBlank()) {
            clauses.add("(ai.asset_tag ILIKE ? OR ai.serial_number ILIKE ? OR ai.model ILIKE ?)");
            String pattern = "%" + search.trim() + "%";
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        return new Filter(clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses), params);
    }

    // ---------------------------------------------------------------- writes

    /** created_at and updated_at appended to the 16 state columns. */
    private static Object[] withTimestamps(Object[] state, Timestamp now) {
        Object[] out = Arrays.copyOf(state, state.length + 2);
        out[state.length] = now;
        out[state.length + 1] = now;
        return out;
    }

    /** The 16 asset_item columns in INSERT/UPDATE order, asset_tag through installed_at. */
    private static Object[] stateParams(AssetState s) {
        return new Object[]{
                s.assetTag(), s.type(), s.model(), s.serialNumber(), s.costPrice(), s.paidSoFar(), s.status(),
                s.acquiredAt() == null ? null : Date.valueOf(s.acquiredAt()),
                s.companyId(), s.stationId(), s.assignedToUserIdxno(), s.linkedNetworkDeviceId(),
                s.linkedNetworkRouterIdxno(), s.linkedCustomerDeviceId(), s.dataQuality(),
                s.installedAt() == null ? null : Timestamp.valueOf(s.installedAt())
        };
    }

    private void insertHistory(Long assetId, String action, List<String> changeTypes,
                               Map<String, Map<String, Object>> changes, String operator, String reason) {
        String changesJson;
        try {
            changesJson = objectMapper.writeValueAsString(changes);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize equipment diff", e);
        }
        jdbcTemplate.update("""
                INSERT INTO asset_item_history (asset_id, action, status, snapshot, operator_username,
                                                change_types, changes, reason, created_at)
                SELECT asset_id, ?, status, to_jsonb(asset_item), ?, string_to_array(?, ','), CAST(? AS jsonb), ?, ?
                FROM asset_item
                WHERE asset_id = ?
                """, action, operator, String.join(",", changeTypes), changesJson, reason,
                Timestamp.valueOf(BusinessTime.nowEat()), assetId);
    }

    /**
     * Case-insensitive, whitespace-insensitive uniqueness, matching the uq_*_ci indexes.
     * Deliberately GLOBAL, not per tenant: a physical serial identifies one device
     * worldwide, and asset tags share one register. A scoped caller can therefore get
     * a 409 for a value held by another company; the message never reveals which
     * asset or company holds it.
     */
    private void requireUnique(String column, String field, String value, Long exceptAssetId) {
        if (value == null) {
            return;
        }
        String sql = "SELECT COUNT(*) FROM asset_item WHERE lower(btrim(" + column + ")) = lower(btrim(?))"
                + (exceptAssetId == null ? "" : " AND asset_id <> ?");
        Long count = exceptAssetId == null
                ? jdbcTemplate.queryForObject(sql, Long.class, value)
                : jdbcTemplate.queryForObject(sql, Long.class, value, exceptAssetId);
        if (count != null && count > 0) {
            throw new ApiException(field + " already exists", HttpStatus.CONFLICT);
        }
    }

    /**
     * Linked rows must belong to the asset's company: the caller's company when scoped,
     * else (SYSADMIN) the company the asset is saved under, so an unscoped caller cannot
     * link another tenant's user or device either. An asset with no company is not
     * checked. Checked only for values this write changes, so legacy links do not block
     * unrelated edits.
     */
    private void requireReferencesInScope(String scope, AssetState before, AssetState after) {
        String owner = scope != null ? scope : after.companyId();
        if (owner == null || owner.isBlank()) {
            return;
        }
        scope = owner;
        if (before != null && !java.util.Objects.equals(before.companyId(), after.companyId())) {
            // Company move: existing links point at the old tenant's rows, so every link is re-checked.
            before = null;
        }
        checkRef(scope, "assignedToUserIdxno", "users", "idxno",
                before == null ? null : before.assignedToUserIdxno(), after.assignedToUserIdxno());
        checkRef(scope, "linkedNetworkDeviceId", "network_device", "id",
                before == null ? null : before.linkedNetworkDeviceId(), after.linkedNetworkDeviceId());
        checkRef(scope, "linkedNetworkRouterIdxno", "network_routers", "idxno",
                before == null ? null : before.linkedNetworkRouterIdxno(), after.linkedNetworkRouterIdxno());
        Long cd = after.linkedCustomerDeviceId();
        if (cd != null && !cd.equals(before == null ? null : before.linkedCustomerDeviceId())) {
            // customer_devices has no company column: ownership is the owning customer's company.
            Long count = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM customer_devices cd
                    JOIN customers c ON c.idxno = cd.customer_idxno
                    WHERE cd.idxno = ? AND c.company_id = ?""", Long.class, cd, scope);
            if (count == null || count == 0) {
                throw new ApiException("linkedCustomerDeviceId does not reference a record in your company",
                        HttpStatus.UNPROCESSABLE_ENTITY);
            }
        }
    }

    private void checkRef(String scope, String field, String table, String idColumn, Long before, Long after) {
        if (after == null || after.equals(before)) {
            return;
        }
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + idColumn
                + " = ? AND company_id = ?", Long.class, after, scope);
        if (count == null || count == 0) {
            throw new ApiException(field + " does not reference a record in your company", HttpStatus.UNPROCESSABLE_ENTITY);
        }
    }

    /**
     * Maps a constraint violation by SQLSTATE: 23503 (foreign key) is a bad link, 23514
     * (check) and 23502 (not null) are invalid values, 23505 (unique) is a 409; anything else is rethrown so
     * the global handler reports it as the server error it is.
     */
    static RuntimeException invalidReference(DataIntegrityViolationException ex) {
        String state = ex.getMostSpecificCause() instanceof SQLException sql ? sql.getSQLState() : null;
        log.warn("Equipment write rejected by a database constraint (SQLSTATE {}): {}", state,
                ex.getMostSpecificCause().getMessage());
        if ("23503".equals(state)) {
            return new ApiException("A linked record (user, device, router or customer device) does not exist",
                    HttpStatus.UNPROCESSABLE_ENTITY);
        }
        if ("23514".equals(state) || "23502".equals(state)) {
            return new ApiException("The asset violates a data rule", HttpStatus.UNPROCESSABLE_ENTITY);
        }
        if ("23505".equals(state)) {
            // A concurrent write won the race past requireUnique; same 409, holder not revealed.
            return new ApiException("assetTag or serialNumber already exists", HttpStatus.CONFLICT);
        }
        return ex;
    }

    private static String reason(String value) {
        return trimToNull(value);
    }

    // ---------------------------------------------------------------- helpers

    static Set<String> clearFields(PatchEquipmentRequest request) {
        Set<String> clear = new HashSet<>();
        if (request.getClearFields() == null) {
            return clear;
        }
        for (String field : request.getClearFields()) {
            if (field == null || !CLEARABLE_FIELDS.contains(field.trim())) {
                throw new ApiException("clearFields contains a field that cannot be cleared: " + field
                        + ". Clearable: " + CLEARABLE_FIELDS.stream().sorted().toList(), HttpStatus.BAD_REQUEST);
            }
            clear.add(field.trim());
        }
        return clear;
    }

    private static void requireNotSetAndCleared(PatchEquipmentRequest r, Set<String> clear) {
        Map<String, Object> provided = new LinkedHashMap<>();
        provided.put("model", r.getModel());
        provided.put("serialNumber", r.getSerialNumber());
        provided.put("acquiredAt", r.getAcquiredAt());
        provided.put("stationId", r.getStationId());
        provided.put("assignedToUserIdxno", r.getAssignedToUserIdxno());
        provided.put("linkedNetworkDeviceId", r.getLinkedNetworkDeviceId());
        provided.put("linkedNetworkRouterIdxno", r.getLinkedNetworkRouterIdxno());
        provided.put("linkedCustomerDeviceId", r.getLinkedCustomerDeviceId());
        provided.put("companyId", r.getCompanyId());
        for (String field : clear) {
            if (provided.get(field) != null) {
                throw new ApiException(field + " cannot be both set and cleared", HttpStatus.BAD_REQUEST);
            }
        }
    }

    private static void requirePaidWithinCost(BigDecimal cost, BigDecimal paid) {
        if (paid.compareTo(cost) > 0) {
            throw new ApiException("paidSoFar must not exceed costPrice", HttpStatus.UNPROCESSABLE_ENTITY);
        }
    }

    private static String operator() {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        if (user == null || user.getUsername() == null) {
            throw new AccessDeniedException("No authenticated operator.");
        }
        return user.getUsername();
    }

    private static <T> T pick(T provided, T current) {
        return provided != null ? provided : current;
    }

    private static String requireText(String field, String value) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            throw new ApiException(field + " is required", HttpStatus.BAD_REQUEST);
        }
        return trimmed;
    }

    /** Null stays null (unchanged); a blank string is rejected: clearing is explicit via clearFields. */
    private static String trimProvided(String field, String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new ApiException(field + " must not be blank; use clearFields to remove a value", HttpStatus.BAD_REQUEST);
        }
        return trimmed;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static String normalizeType(String type) {
        String normalized = normalize(type);
        if (!TYPES.contains(normalized)) {
            throw new ApiException("Invalid asset type", HttpStatus.UNPROCESSABLE_ENTITY);
        }
        return normalized;
    }

    static String normalizeStatus(String status) {
        String normalized = normalize(status);
        if (!STATUSES.contains(normalized)) {
            throw new ApiException("Invalid asset status", HttpStatus.UNPROCESSABLE_ENTITY);
        }
        return normalized;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private Map<String, Long> groupCounts(String sql, Object[] args) {
        Map<String, Long> result = new LinkedHashMap<>();
        jdbcTemplate.query(sql, (RowCallbackHandler) rs -> result.put(rs.getString(1), rs.getLong(2)), args);
        return result;
    }

    private JsonNode parseJson(String json) {
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static List<String> textArray(Array array) throws SQLException {
        if (array == null) {
            return null;
        }
        Object value = array.getArray();
        return value instanceof String[] strings ? List.of(strings) : null;
    }

    private static Long longOrNull(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    static BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    record Filter(String where, List<Object> params) {
    }
}
