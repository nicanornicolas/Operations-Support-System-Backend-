package com.ikonex.ibs_api.notification.staffalerts;

import com.ikonex.ibs_api.security.Roles;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Finds the people an alert goes to. Reads across companies, so it is called under the
 * platform scope; every query names the company (or investor) it wants.
 */
@Component
@RequiredArgsConstructor
class StaffAlertRecipients {

    /** A person to tell. {@code accountType}/{@code accountId} key their alert settings. */
    record Recipient(String accountType, String accountId, String roleKey, String name, String email, String phone) {
        boolean hasSettings() {
            return !"INVESTOR".equals(accountType);
        }
    }

    /** users.role_key, or the role key the old role code stands for. */
    static final String ROLE_KEY_SQL = """
            COALESCE(u.role_key, CASE u.role WHEN '01' THEN 'COMPANY_ADMIN' WHEN '02' THEN 'MANAGEMENT'
                                             WHEN '03' THEN 'FINANCE_MANAGER' WHEN '04' THEN 'INVESTOR' END)
            """;

    private static final String ACTIVE_STAFF = """
            u.deleted_at IS NULL AND COALESCE(u.isactive, true) AND COALESCE(u.can_login, true)
              AND u.role NOT IN ('05', 'CUSTOMER')
            """;

    private final JdbcTemplate jdbc;

    List<Recipient> resolve(StaffAlert alert, String companyCode) {
        StaffAlert.Audience audience = alert.audience();
        Map<String, Recipient> found = new LinkedHashMap<>();
        if (alert.tenantId() != null && (!audience.roles().isEmpty() || !audience.stationRoles().isEmpty())) {
            for (Map<String, Object> row : jdbc.queryForList("""
                    SELECT u.idxno, %s AS role_key, u.full_name, u.username, u.email, u.phone_number, u.station_id
                      FROM users u
                     WHERE (u.tenant_id = ? OR (u.tenant_id IS NULL AND lower(u.company_id) = lower(?)))
                       AND %s
                    """.formatted(ROLE_KEY_SQL, ACTIVE_STAFF), alert.tenantId(), companyCode)) {
                String roleKey = (String) row.get("role_key");
                String station = (String) row.get("station_id");
                boolean byRole = audience.roles().contains(roleKey);
                boolean byStation = audience.stationRoles().contains(roleKey)
                        && (station == null || station.isBlank() || audience.stationIdxno() == null
                        || station.trim().equals(String.valueOf(audience.stationIdxno())));
                if (byRole || byStation) {
                    add(found, user(row));
                }
            }
        }
        if (!audience.userIds().isEmpty()) {
            for (Long id : audience.userIds()) {
                jdbc.queryForList("""
                        SELECT u.idxno, %s AS role_key, u.full_name, u.username, u.email, u.phone_number
                          FROM users u WHERE u.idxno = ? AND %s
                        """.formatted(ROLE_KEY_SQL, ACTIVE_STAFF), id).forEach(row -> add(found, user(row)));
            }
        }
        UUID investorId = audience.investorId();
        if (investorId == null && audience.routerIdxno() != null) {
            investorId = currentOwner(audience.routerIdxno());
        }
        if (investorId != null) {
            for (Map<String, Object> row : jdbc.queryForList("""
                    SELECT u.idxno, 'INVESTOR' AS role_key, u.full_name, u.username, u.email, u.phone_number
                      FROM users u WHERE u.investor_id = ? AND u.role = ? AND %s
                    """.formatted(ACTIVE_STAFF), investorId, Roles.CODE_INVESTOR)) {
                add(found, user(row));
            }
            jdbc.queryForList("SELECT id, legal_name, email, phone FROM investors WHERE id = ?", investorId)
                    .forEach(row -> add(found, new Recipient("INVESTOR", String.valueOf(row.get("id")), Roles.INVESTOR,
                            (String) row.get("legal_name"), (String) row.get("email"), (String) row.get("phone"))));
        }
        if (audience.platformAdmins()) {
            for (Map<String, Object> row : jdbc.queryForList(
                    "SELECT idxno, username, email, phonenumber FROM apiuser WHERE NOT COALESCE(locked, false)")) {
                add(found, new Recipient("PLATFORM_ADMIN", String.valueOf(row.get("idxno")), Roles.SYSADMIN,
                        (String) row.get("username"), (String) row.get("email"), (String) row.get("phonenumber")));
            }
        }
        return new ArrayList<>(found.values());
    }

    /**
     * The investor that holds the router today, if any. Ownership is recorded against the
     * router's network_device row, which points back at network_routers through router_id.
     */
    UUID currentOwner(long routerIdxno) {
        return jdbc.query("""
                SELECT h.investor_id FROM router_ownership_history h
                  JOIN network_device d ON d.id = h.router_id
                 WHERE d.router_id = ? AND (h.end_date IS NULL OR h.end_date > now()) AND h.start_date <= now()
                 ORDER BY h.start_date DESC LIMIT 1
                """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, routerIdxno);
    }

    private static Recipient user(Map<String, Object> row) {
        String name = (String) row.get("full_name");
        return new Recipient("USER", String.valueOf(row.get("idxno")), (String) row.get("role_key"),
                name == null || name.isBlank() ? (String) row.get("username") : name.trim(),
                (String) row.get("email"), (String) row.get("phone_number"));
    }

    private static void add(Map<String, Recipient> found, Recipient recipient) {
        found.putIfAbsent(recipient.accountType() + ":" + recipient.accountId(), recipient);
    }
}
