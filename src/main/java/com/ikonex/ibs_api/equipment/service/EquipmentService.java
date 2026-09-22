package com.ikonex.ibs_api.equipment.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.equipment.dto.AssetItemResponse;
import com.ikonex.ibs_api.equipment.dto.CreateEquipmentRequest;
import com.ikonex.ibs_api.equipment.dto.EquipmentHistoryResponse;
import com.ikonex.ibs_api.equipment.dto.EquipmentKpis;
import com.ikonex.ibs_api.equipment.dto.EquipmentListResponse;
import com.ikonex.ibs_api.equipment.dto.PatchEquipmentRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class EquipmentService {

    private static final Set<String> TYPES = Set.of("ROUTER", "SWITCH", "CPE_MODEM", "ONU", "ANTENNA", "SMART_TV", "WIFI_AP", "CABLE");
    private static final Set<String> STATUSES = Set.of("IN_STOCK", "INSTALLED", "RETURNED", "DAMAGED", "SOLD", "RMA");

    private final JdbcTemplate jdbcTemplate;

    @Transactional(readOnly = true)
    public EquipmentListResponse list(String status, String type, Pageable pageable, String search) {
        Filter filter = filter(status, type, search);
        List<Object> params = new ArrayList<>(filter.params());
        params.add(pageable.getPageSize());
        params.add(pageable.getOffset());
        List<AssetItemResponse> rows = jdbcTemplate.query("""
                SELECT ai.asset_id, ai.asset_tag, ai.asset_type::text AS asset_type, ai.model, ai.serial_number,
                       ai.status::text AS status, ai.cost_price, ai.paid_so_far, ai.created_at,
                       COALESCE(u.full_name, u.username) AS assigned_subscriber_name
                FROM asset_item ai
                LEFT JOIN users u ON u.idxno = ai.assigned_to_user_idxno
                %s
                ORDER BY ai.created_at DESC, ai.asset_id DESC
                LIMIT ? OFFSET ?
                """.formatted(filter.where()), this::mapAsset, params.toArray());
        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM asset_item ai " + filter.where(),
                Long.class, filter.params().toArray());
        return EquipmentListResponse.builder()
                .kpis(kpis())
                .items(new PageImpl<>(rows, pageable, total == null ? 0 : total))
                .build();
    }

    @Transactional
    public AssetItemResponse create(CreateEquipmentRequest request) {
        String type = normalizeType(request.getType());
        String status = normalizeStatus(request.getStatus());
        requireUnique("asset_tag", request.getAssetTag(), null);
        requireUnique("serial_number", request.getSerialNumber(), null);
        KeyHolder keyHolder = new GeneratedKeyHolder();
        try {
            jdbcTemplate.update(connection -> {
                PreparedStatement ps = connection.prepareStatement("""
                        INSERT INTO asset_item (
                            asset_tag, asset_type, model, serial_number, cost_price, paid_so_far, status,
                            acquired_at, company_id, station_id, assigned_to_user_idxno, linked_network_device_id,
                            linked_network_router_idxno, linked_customer_device_id, created_at, updated_at
                        )
                        VALUES (?, CAST(? AS asset_item_type), ?, ?, ?, ?, CAST(? AS asset_item_status),
                                ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, Statement.RETURN_GENERATED_KEYS);
                LocalDateTime now = BusinessTime.nowEat();
                bindAsset(ps, request.getAssetTag(), type, request.getModel(), request.getSerialNumber(),
                        request.getCostPrice(), request.getPaidSoFar(), status, request.getAcquiredAt(),
                        request.getCompanyId(), request.getStationId(), request.getAssignedToUserIdxno(),
                        request.getLinkedNetworkDeviceId(), request.getLinkedNetworkRouterIdxno(),
                        request.getLinkedCustomerDeviceId(), now);
                return ps;
            }, keyHolder);
        } catch (DuplicateKeyException ex) {
            throw new ApiException("Asset tag or serial number already exists", HttpStatus.CONFLICT);
        }
        Long assetId = keyHolder.getKey().longValue();
        insertHistory(assetId, "CREATE");
        return get(assetId);
    }

    @Transactional
    public AssetItemResponse patch(Long assetId, PatchEquipmentRequest request) {
        ensureExists(assetId);
        if (request.getSerialNumber() != null && !request.getSerialNumber().isBlank()) {
            requireUnique("serial_number", request.getSerialNumber(), assetId);
        }
        List<String> sets = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        addCastSet(sets, params, "asset_type", "asset_item_type", request.getType() == null ? null : normalizeType(request.getType()));
        addSet(sets, params, "model", request.getModel());
        addSet(sets, params, "serial_number", request.getSerialNumber());
        addSet(sets, params, "cost_price", request.getCostPrice());
        addSet(sets, params, "paid_so_far", request.getPaidSoFar());
        addCastSet(sets, params, "status", "asset_item_status", request.getStatus() == null ? null : normalizeStatus(request.getStatus()));
        addSet(sets, params, "acquired_at", request.getAcquiredAt() == null ? null : Date.valueOf(request.getAcquiredAt()));
        addSet(sets, params, "company_id", request.getCompanyId());
        addSet(sets, params, "station_id", request.getStationId());
        addSet(sets, params, "assigned_to_user_idxno", request.getAssignedToUserIdxno());
        addSet(sets, params, "linked_network_device_id", request.getLinkedNetworkDeviceId());
        addSet(sets, params, "linked_network_router_idxno", request.getLinkedNetworkRouterIdxno());
        addSet(sets, params, "linked_customer_device_id", request.getLinkedCustomerDeviceId());
        sets.add("updated_at = ?");
        params.add(Timestamp.valueOf(BusinessTime.nowEat()));
        params.add(assetId);
        jdbcTemplate.update("UPDATE asset_item SET " + String.join(", ", sets) + " WHERE asset_id = ?", params.toArray());
        insertHistory(assetId, "UPDATE");
        return get(assetId);
    }

    @Transactional(readOnly = true)
    public AssetItemResponse get(Long assetId) {
        return jdbcTemplate.query("""
                SELECT ai.asset_id, ai.asset_tag, ai.asset_type::text AS asset_type, ai.model, ai.serial_number,
                       ai.status::text AS status, ai.cost_price, ai.paid_so_far, ai.created_at,
                       COALESCE(u.full_name, u.username) AS assigned_subscriber_name
                FROM asset_item ai
                LEFT JOIN users u ON u.idxno = ai.assigned_to_user_idxno
                WHERE ai.asset_id = ?
                """, this::mapAsset, assetId).stream()
                .findFirst()
                .orElseThrow(() -> new ApiException("Asset not found", HttpStatus.NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public List<EquipmentHistoryResponse> history(Long assetId) {
        ensureExists(assetId);
        return jdbcTemplate.query("""
                SELECT history_id, asset_id, action, status::text AS status, snapshot::text AS snapshot, created_at
                FROM asset_item_history
                WHERE asset_id = ?
                ORDER BY created_at ASC, history_id ASC
                """, (rs, rowNum) -> EquipmentHistoryResponse.builder()
                .historyId(rs.getLong("history_id"))
                .assetId(rs.getLong("asset_id"))
                .action(rs.getString("action"))
                .status(rs.getString("status"))
                .snapshot(rs.getString("snapshot"))
                .createdAt(rs.getTimestamp("created_at").toLocalDateTime())
                .build(), assetId);
    }

    private EquipmentKpis kpis() {
        return EquipmentKpis.builder()
                .totalAssets(valueLong("SELECT COUNT(*) FROM asset_item"))
                .byType(groupCounts("SELECT asset_type::text, COUNT(*) FROM asset_item GROUP BY asset_type::text ORDER BY asset_type::text"))
                .byStatus(groupCounts("SELECT status::text, COUNT(*) FROM asset_item GROUP BY status::text ORDER BY status::text"))
                .totalCost(valueMoney("SELECT COALESCE(SUM(cost_price), 0) FROM asset_item"))
                .totalUnpaid(valueMoney("SELECT COALESCE(SUM(GREATEST(cost_price - paid_so_far, 0)), 0) FROM asset_item WHERE paid_so_far < cost_price"))
                .installedThisMonthCount(valueLong("SELECT COUNT(*) FROM asset_item WHERE status = 'INSTALLED' AND date_trunc('month', created_at) = date_trunc('month', CURRENT_TIMESTAMP)"))
                .damagedCount(valueLong("SELECT COUNT(*) FROM asset_item WHERE status = 'DAMAGED'"))
                .build();
    }

    private AssetItemResponse mapAsset(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        String status = rs.getString("status");
        return AssetItemResponse.builder()
                .id(rs.getLong("asset_id"))
                .name(rs.getString("asset_tag"))
                .type(rs.getString("asset_type"))
                .model(rs.getString("model"))
                .serialNumber(rs.getString("serial_number"))
                .status(status)
                .costPrice(scale(rs.getBigDecimal("cost_price")))
                .paidSoFar(scale(rs.getBigDecimal("paid_so_far")))
                .createdAt(rs.getTimestamp("created_at").toLocalDateTime())
                .assignedSubscriberName(rs.getString("assigned_subscriber_name"))
                .returned("RETURNED".equals(status))
                .damaged("DAMAGED".equals(status))
                .sold("SOLD".equals(status))
                .build();
    }

    private Filter filter(String status, String type, String search) {
        List<String> clauses = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            clauses.add("ai.status = CAST(? AS asset_item_status)");
            params.add(normalizeStatus(status));
        }
        if (type != null && !type.isBlank()) {
            clauses.add("ai.asset_type = CAST(? AS asset_item_type)");
            params.add(normalizeType(type));
        }
        if (search != null && !search.isBlank()) {
            clauses.add("(ai.asset_tag ILIKE ? OR ai.serial_number ILIKE ? OR ai.model ILIKE ?)");
            String pattern = "%" + search.trim() + "%";
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        return new Filter(clauses.isEmpty() ? "" : "WHERE " + String.join(" AND ", clauses), params);
    }

    private void bindAsset(PreparedStatement ps, String assetTag, String type, String model, String serialNumber,
                           BigDecimal costPrice, BigDecimal paidSoFar, String status, LocalDate acquiredAt,
                           String companyId, String stationId, Long assignedToUserIdxno, Long linkedNetworkDeviceId,
                           Long linkedNetworkRouterIdxno, Long linkedCustomerDeviceId, LocalDateTime now)
            throws java.sql.SQLException {
        ps.setString(1, assetTag);
        ps.setString(2, type);
        ps.setString(3, model);
        ps.setString(4, serialNumber);
        ps.setBigDecimal(5, scale(costPrice));
        ps.setBigDecimal(6, scale(paidSoFar));
        ps.setString(7, status);
        ps.setObject(8, acquiredAt == null ? null : Date.valueOf(acquiredAt));
        ps.setString(9, companyId);
        ps.setString(10, stationId);
        ps.setObject(11, assignedToUserIdxno);
        ps.setObject(12, linkedNetworkDeviceId);
        ps.setObject(13, linkedNetworkRouterIdxno);
        ps.setObject(14, linkedCustomerDeviceId);
        ps.setTimestamp(15, Timestamp.valueOf(now));
        ps.setTimestamp(16, Timestamp.valueOf(now));
    }

    private void insertHistory(Long assetId, String action) {
        jdbcTemplate.update("""
                INSERT INTO asset_item_history (asset_id, action, status, snapshot)
                SELECT asset_id, ?, status, to_jsonb(asset_item)
                FROM asset_item
                WHERE asset_id = ?
                """, action, assetId);
    }

    private void ensureExists(Long assetId) {
        if (valueLong("SELECT COUNT(*) FROM asset_item WHERE asset_id = ?", assetId) == 0) {
            throw new ApiException("Asset not found", HttpStatus.NOT_FOUND);
        }
    }

    private void requireUnique(String column, String value, Long exceptAssetId) {
        if (value == null || value.isBlank()) {
            throw new ApiException(column + " is required", HttpStatus.BAD_REQUEST);
        }
        String sql = "SELECT COUNT(*) FROM asset_item WHERE " + column + " = ?" +
                (exceptAssetId == null ? "" : " AND asset_id <> ?");
        Long count = exceptAssetId == null
                ? valueLong(sql, value)
                : valueLong(sql, value, exceptAssetId);
        if (count > 0) {
            throw new ApiException(column + " already exists", HttpStatus.CONFLICT);
        }
    }

    private void addSet(List<String> sets, List<Object> params, String column, Object value) {
        if (value != null) {
            sets.add(column + " = ?");
            params.add(value);
        }
    }

    private void addCastSet(List<String> sets, List<Object> params, String column, String enumType, String value) {
        if (value != null) {
            sets.add(column + " = CAST(? AS " + enumType + ")");
            params.add(value);
        }
    }

    private String normalizeType(String type) {
        String normalized = normalize(type);
        if (!TYPES.contains(normalized)) {
            throw new ApiException("Invalid asset type", HttpStatus.UNPROCESSABLE_ENTITY);
        }
        return normalized;
    }

    private String normalizeStatus(String status) {
        String normalized = normalize(status);
        if (!STATUSES.contains(normalized)) {
            throw new ApiException("Invalid asset status", HttpStatus.UNPROCESSABLE_ENTITY);
        }
        return normalized;
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private Map<String, Long> groupCounts(String sql) {
        Map<String, Long> result = new LinkedHashMap<>();
        jdbcTemplate.query(sql, (RowCallbackHandler) rs -> result.put(rs.getString(1), rs.getLong(2)));
        return result;
    }

    private Long valueLong(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    private BigDecimal valueMoney(String sql) {
        return scale(jdbcTemplate.queryForObject(sql, BigDecimal.class));
    }

    private BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private record Filter(String where, List<Object> params) {
    }
}
