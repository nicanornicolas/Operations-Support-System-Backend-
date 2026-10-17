package com.ikonex.ibs_api.hotspotaccount;

import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.HotspotAccountView;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.Purchase;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * SQL for hotspot_accounts. Row security applies: callers run under the company's binding
 * (writes) or the request's binding (reads), so a company only ever sees its own accounts.
 */
@Repository
@RequiredArgsConstructor
public class HotspotAccountRepository {

    /** A settled hotspot purchase, as the payment left it. */
    public record PaidSession(long sessionId, UUID tenantId, String companyCode, String macAddress,
                              String clientPhone, String payerPhone, Long routerId, String stationId,
                              Long accountId, BigDecimal amount) {
    }

    /** What a staff action needs to know about one account. */
    public record AccountSecret(long id, UUID tenantId, String username, String phone, String pinEncrypted) {
    }

    private static final String PAID_SESSION = """
            SELECT hs.id, hs.tenant_id,
                   COALESCE(NULLIF(hs.company_id, ''), NULLIF(tp.company_id, '')) AS company_code,
                   hs.mac_address, hs.client_phone, hs.payer_phone, hs.device_id, hs.station_id,
                   hs.account_id, COALESCE(hs.amount_paid, tp.amount) AS amount
              FROM trigger_payments tp
              JOIN hotspot_session hs ON hs.id = tp.session_id
             WHERE tp.id = ?""";

    private static final String VIEW_SELECT = """
            SELECT a.id, a.username, a.mac_address, a.phone, a.status, a.last_router_id, nd.name AS router_name,
                   a.station_id, a.payments_count, a.total_paid, a.first_seen_at, a.last_payment_at,
                   a.credentials_sent_at,
                   cur.id AS cur_id, cur.package_name AS cur_package, cur.amount_paid AS cur_amount,
                   cur.session_status AS cur_status, cur.started_at AS cur_started, cur.expires_at AS cur_expires,
                   cur.mpesa_reference AS cur_reference, cur.device_id AS cur_router
              FROM hotspot_accounts a
              LEFT JOIN network_device nd ON nd.id = a.last_router_id
              LEFT JOIN LATERAL (
                    SELECT hs.id, hs.package_name, hs.amount_paid, hs.session_status, hs.started_at,
                           hs.expires_at, hs.mpesa_reference, hs.device_id
                      FROM hotspot_session hs
                     WHERE hs.account_id = a.id
                     ORDER BY hs.id DESC
                     LIMIT 1) cur ON true
            """;

    private static final String FILTER = """
             WHERE (CAST(? AS text) IS NULL
                    OR a.username ILIKE ? OR a.phone LIKE ? OR a.mac_address LIKE ?)
               AND (CAST(? AS bigint) IS NULL OR a.last_router_id = ?)
            """;

    private final JdbcTemplate jdbc;

    // ---- payment side -------------------------------------------------------------------

    public Optional<PaidSession> findPaidSession(UUID paymentId) {
        return jdbc.query(PAID_SESSION, (rs, i) -> new PaidSession(
                rs.getLong("id"), rs.getObject("tenant_id", UUID.class), rs.getString("company_code"),
                rs.getString("mac_address"), rs.getString("client_phone"), rs.getString("payer_phone"),
                (Long) rs.getObject("device_id", Long.class), rs.getString("station_id"),
                (Long) rs.getObject("account_id", Long.class), rs.getBigDecimal("amount")), paymentId)
                .stream().findFirst();
    }

    public Optional<Long> findIdByMac(UUID tenantId, String mac) {
        return jdbc.query("SELECT id FROM hotspot_accounts WHERE tenant_id = ? AND mac_address = ?",
                (rs, i) -> rs.getLong(1), tenantId, mac).stream().findFirst();
    }

    /** Creates the account; empty when another purchase of the same device created it first. */
    public Optional<Long> insertIfAbsent(UUID tenantId, String usernamePrefix, String mac, String phone,
                                        String pinEncrypted, Long routerId, String stationId) {
        return jdbc.query("""
                        INSERT INTO hotspot_accounts (tenant_id, username, mac_address, phone, pin_encrypted,
                                                      first_router_id, last_router_id, station_id)
                        VALUES (?, ? || nextval('hotspot_account_no_seq'), ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (tenant_id, mac_address) DO NOTHING
                        RETURNING id""",
                (rs, i) -> rs.getLong(1),
                tenantId, usernamePrefix, mac, phone, pinEncrypted, routerId, routerId, stationId)
                .stream().findFirst();
    }

    /** Links a purchase to its account; false when it was already linked (event delivered twice). */
    public boolean linkSession(long sessionId, long accountId) {
        return jdbc.update("UPDATE hotspot_session SET account_id = ? WHERE id = ? AND account_id IS NULL",
                accountId, sessionId) == 1;
    }

    public void recordPayment(long accountId, BigDecimal amount, String phone, Long routerId, String stationId) {
        jdbc.update("""
                        UPDATE hotspot_accounts
                           SET payments_count = payments_count + 1,
                               total_paid = total_paid + COALESCE(?, 0),
                               last_payment_at = now(),
                               phone = COALESCE(?, phone),
                               last_router_id = COALESCE(?, last_router_id),
                               station_id = COALESCE(?, station_id),
                               updated_at = now()
                         WHERE id = ?""",
                amount, phone, routerId, stationId, accountId);
    }

    public Optional<String> companyAlias(UUID tenantId) {
        return jdbc.query("SELECT alias FROM companies WHERE id = ?", (rs, i) -> rs.getString(1), tenantId)
                .stream().findFirst();
    }

    public Optional<String> companyName(UUID tenantId) {
        return jdbc.query("SELECT name FROM companies WHERE id = ?", (rs, i) -> rs.getString(1), tenantId)
                .stream().findFirst();
    }

    // ---- staff side ---------------------------------------------------------------------

    public List<HotspotAccountView> search(String search, Long routerId, int limit, int offset) {
        List<Object> args = filterArgs(search, routerId);
        args.add(limit);
        args.add(offset);
        return jdbc.query(VIEW_SELECT + FILTER + " ORDER BY a.last_payment_at DESC NULLS LAST, a.id DESC LIMIT ? OFFSET ?",
                VIEW_MAPPER, args.toArray());
    }

    public long count(String search, Long routerId) {
        Long total = jdbc.queryForObject("SELECT count(*) FROM hotspot_accounts a" + FILTER, Long.class,
                filterArgs(search, routerId).toArray());
        return total == null ? 0 : total;
    }

    public Optional<HotspotAccountView> find(long id) {
        return jdbc.query(VIEW_SELECT + " WHERE a.id = ?", VIEW_MAPPER, id).stream().findFirst();
    }

    public List<Purchase> purchases(long accountId, int limit) {
        return jdbc.query("""
                        SELECT id, package_name, amount_paid, session_status, started_at, expires_at,
                               mpesa_reference, device_id
                          FROM hotspot_session
                         WHERE account_id = ?
                         ORDER BY id DESC
                         LIMIT ?""",
                (rs, i) -> new Purchase(rs.getLong("id"), rs.getString("package_name"), rs.getBigDecimal("amount_paid"),
                        rs.getString("session_status"), time(rs, "started_at"), time(rs, "expires_at"),
                        rs.getString("mpesa_reference"), (Long) rs.getObject("device_id", Long.class)),
                accountId, limit);
    }

    public Optional<AccountSecret> secret(long id) {
        return jdbc.query("SELECT id, tenant_id, username, phone, pin_encrypted FROM hotspot_accounts WHERE id = ?",
                (rs, i) -> new AccountSecret(rs.getLong("id"), rs.getObject("tenant_id", UUID.class),
                        rs.getString("username"), rs.getString("phone"), rs.getString("pin_encrypted")), id)
                .stream().findFirst();
    }

    public Optional<String> username(long id) {
        return jdbc.query("SELECT username FROM hotspot_accounts WHERE id = ?", (rs, i) -> rs.getString(1), id)
                .stream().findFirst();
    }

    /** @return rows changed: 0 when the account is not in the caller's company */
    public int updatePin(long id, String pinEncrypted) {
        return jdbc.update("UPDATE hotspot_accounts SET pin_encrypted = ?, updated_at = now() WHERE id = ?", pinEncrypted, id);
    }

    public void markCredentialsSent(long id) {
        jdbc.update("UPDATE hotspot_accounts SET credentials_sent_at = now() WHERE id = ?", id);
    }

    // ---- helpers ------------------------------------------------------------------------

    private static List<Object> filterArgs(String search, Long routerId) {
        String term = search == null || search.isBlank() ? null : search.trim();
        String like = term == null ? null : "%" + term + "%";
        String phone = term == null ? null : "%" + HotspotAccountService.phoneSearchTerm(term) + "%";
        String mac = term == null ? null : "%" + term.toUpperCase().replace('-', ':') + "%";
        List<Object> args = new ArrayList<>();
        args.add(term);
        args.add(like);
        args.add(phone);
        args.add(mac);
        args.add(routerId);
        args.add(routerId);
        return args;
    }

    private static final RowMapper<HotspotAccountView> VIEW_MAPPER = (rs, i) -> {
        Long currentId = (Long) rs.getObject("cur_id", Long.class);
        Purchase latest = currentId == null ? null : new Purchase(currentId, rs.getString("cur_package"),
                rs.getBigDecimal("cur_amount"), rs.getString("cur_status"), time(rs, "cur_started"),
                time(rs, "cur_expires"), rs.getString("cur_reference"), (Long) rs.getObject("cur_router", Long.class));
        return new HotspotAccountView(rs.getLong("id"), rs.getString("username"), rs.getString("mac_address"),
                rs.getString("phone"), rs.getString("status"), (Long) rs.getObject("last_router_id", Long.class),
                rs.getString("router_name"), rs.getString("station_id"), rs.getInt("payments_count"),
                rs.getBigDecimal("total_paid"), time(rs, "first_seen_at"), time(rs, "last_payment_at"),
                time(rs, "credentials_sent_at"), latest);
    };

    private static LocalDateTime time(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }
}
