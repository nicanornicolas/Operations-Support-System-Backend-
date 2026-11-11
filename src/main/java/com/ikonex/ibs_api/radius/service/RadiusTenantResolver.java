package com.ikonex.ibs_api.radius.service;

import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Finds the company a RADIUS request belongs to, so the request is handled under that
 * company (tenancy R2, blueprint D-10). RADIUS requests carry no signed-in user.
 * <p>
 * The router the request came from decides (its management address is unique on the
 * platform). When the router is not sent or not known, the subscriber's own record is used:
 * PPPoE account by username, hotspot session by voucher or device MAC. Usernames and
 * vouchers are still unique across the platform; when that changes (uniqueness per
 * company) the router must be the only anchor.
 * </p>
 * Plain JDBC on purpose: each lookup uses its own short connection, so the request's own
 * connection is first taken under the company found here (see TenantSwitchGuard).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RadiusTenantResolver {

    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    /** Runs {@code work} under the company found, or under platform scope when none is found. */
    public <T> T call(UUID tenantId, String actor, Supplier<T> work) {
        return tenantId != null ? tenantRunner.callForTenant(tenantId, actor, work) : tenantRunner.callAsPlatform(actor, work);
    }

    /** PPPoE authentication: the router, else the account's own company. */
    public UUID forPppoeAuth(String nasAddress, String routerAddress, String username) {
        return lookup(() -> {
            UUID byRouter = firstNonNull(byRouterAddress(routerAddress), byRouterAddress(nasAddress));
            return byRouter != null ? byRouter
                    : one("SELECT tenant_id FROM pppoe_accounts WHERE username = ? AND tenant_id IS NOT NULL LIMIT 1", username);
        });
    }

    /** Accounting sent by webhook: the router when the sender includes it, else the session's company. */
    public UUID forAccounting(String nasAddress, String username, String callingStationId) {
        return lookup(() -> {
            UUID byRouter = byRouterAddress(nasAddress);
            return byRouter != null ? byRouter : bySession(username, callingStationId);
        });
    }

    /** Accounting read from the radacct table: the router recorded on the row, else the session's company. */
    public UUID forRadacctRow(long radacctId, String username, String callingStationId) {
        return lookup(() -> {
            UUID byRouter = one("""
                    SELECT d.tenant_id
                      FROM radacct r
                      -- nasipaddress is text here and inet in stock FreeRADIUS schemas: this reads both
                      JOIN network_device d ON split_part(r.nasipaddress::text, '/', 1) IN (d.ip_address, d.vpn_ip)
                     WHERE r.radacctid = ? AND d.tenant_id IS NOT NULL
                     ORDER BY d.active DESC
                     LIMIT 1
                    """, radacctId);
            return byRouter != null ? byRouter : bySession(username, callingStationId);
        });
    }

    /**
     * The company of the hotspot purchase a RADIUS record belongs to (by voucher code, else the
     * device's active purchase), for a record the router's company does not explain: a purchase
     * can be booked to another company than its router's (shared paybill, a router that changed
     * hands), and read under the router's company it cannot be seen.
     */
    public UUID forHotspotPurchase(String username, String callingStationId) {
        return lookup(() -> bySession(username, callingStationId));
    }

    private UUID byRouterAddress(String address) {
        if (address == null || address.isBlank()) {
            return null;
        }
        return one("""
                SELECT tenant_id FROM network_device
                 WHERE (ip_address = ? OR vpn_ip = ?) AND tenant_id IS NOT NULL
                 ORDER BY active DESC
                 LIMIT 1
                """, address.trim(), address.trim());
    }

    /** Hotspot: the voucher's latest session, else the device's active session. */
    private UUID bySession(String username, String callingStationId) {
        UUID byVoucher = username == null || username.isBlank() ? null : one(
                "SELECT tenant_id FROM hotspot_session WHERE voucher_code = ? AND tenant_id IS NOT NULL ORDER BY created_at DESC LIMIT 1",
                username.trim());
        if (byVoucher != null) {
            return byVoucher;
        }
        String mac = firstNonNull(normalizeMac(callingStationId), normalizeMac(username));
        return mac == null ? null : one("""
                SELECT tenant_id FROM hotspot_session
                 WHERE mac_address = ? AND session_status = 'ACTIVE' AND tenant_id IS NOT NULL
                 ORDER BY created_at DESC
                 LIMIT 1
                """, mac);
    }

    /** AA:BB:CC:DD:EE:FF from any 12-hex spelling; null for anything else. */
    static String normalizeMac(String raw) {
        if (raw == null) {
            return null;
        }
        String hex = raw.replaceAll("[^0-9A-Fa-f]", "").toUpperCase();
        return hex.length() == 12 && raw.replaceAll("[0-9A-Fa-f:.\\-\\s]", "").isEmpty()
                ? hex.replaceAll("(..)(?!$)", "$1:") : null;
    }

    private UUID one(String sql, Object... args) {
        List<UUID> found = jdbcTemplate.query(sql, (rs, row) -> rs.getObject(1, UUID.class), args);
        return found.isEmpty() ? null : found.get(0);
    }

    /** A failed lookup must not fail the RADIUS request: it is then handled with no company, as before. */
    private UUID lookup(Supplier<UUID> query) {
        try {
            return tenantRunner.callAsPlatform("radius:resolve", query);
        } catch (RuntimeException ex) {
            log.warn("[RADIUS] Could not resolve the company of a request: {}", ex.getMessage());
            return null;
        }
    }

    private static <T> T firstNonNull(T a, T b) {
        return a != null ? a : b;
    }
}
