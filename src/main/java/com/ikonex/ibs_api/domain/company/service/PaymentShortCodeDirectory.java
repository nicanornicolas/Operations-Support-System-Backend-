package com.ikonex.ibs_api.domain.company.service;

import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Who uses a paybill or till number, across every company.
 * <p>
 * Row security shows a company only its own payment accounts, so asking "is this short code
 * taken?" from inside one company's work always answers no. These reads run in platform
 * scope (plain JDBC, on a connection of their own) and return only what the callers need.
 * </p>
 */
@Component
@RequiredArgsConstructor
public class PaymentShortCodeDirectory {

    /** Owner of receipts paid into a receiving account for the system fee, not to a company. */
    public static final String PLATFORM_FEE = "PLATFORM_FEE";

    private final JdbcTemplate jdbc;
    private final CompanyWork companyWork;

    /** One active account with the short code. Credentials stay encrypted. */
    public record Use(UUID accountId, UUID companyId, UUID tenantId, String companyCode, String companyName,
                      String accountType, boolean shared, boolean isDefault,
                      String encryptedConsumerKey, String encryptedConsumerSecret, String encryptedPasskey) {

        public boolean credentialsComplete() {
            return notBlank(encryptedConsumerKey) && notBlank(encryptedConsumerSecret) && notBlank(encryptedPasskey);
        }

        private static boolean notBlank(String value) {
            return value != null && !value.isBlank();
        }
    }

    /** Every active account with this provider and short code, whichever company holds it. */
    public List<Use> activeUses(String provider, String shortCode) {
        return companyWork.callUnder(null, "payment-accounts:short-code", () -> jdbc.query("""
                SELECT pa.id, pa.company_id, pa.tenant_id, c.code, c.name, pa.account_type, pa.shared, pa.is_default,
                       pa.encrypted_consumer_key, pa.encrypted_consumer_secret, pa.encrypted_passkey
                  FROM payment_accounts pa
                  JOIN companies c ON c.id = pa.company_id
                 WHERE pa.is_active AND pa.provider = ? AND pa.short_code = ?
                 ORDER BY pa.is_default DESC, pa.created_at
                """, (rs, n) -> new Use(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBoolean(7),
                rs.getBoolean(8), rs.getString(9), rs.getString(10), rs.getString(11)), provider, shortCode));
    }

    /**
     * Marks another company's account as shared. Written under that company (row security lets
     * no one else change it), on its own connection, so it is kept even if the caller's own
     * work later fails: a shared mark on a paybill only one company uses changes nothing.
     */
    public void markShared(Use use) {
        companyWork.runUnder(use.tenantId(), "payment-accounts:share", () ->
                jdbc.update("UPDATE payment_accounts SET shared = true, updated_at = now() WHERE id = ? AND NOT shared",
                        use.accountId()));
    }

    /**
     * Company code (upper case) to the codes of every company whose DEFAULT paybill is the same
     * shared short code, sorted; only groups of two or more. The default paybill is the one
     * whose Safaricom statement a company's reconciliation reads.
     */
    public Map<String, List<String>> sharedPaybillGroups() {
        Map<String, List<String>> byShortCode = new LinkedHashMap<>();
        companyWork.callUnder(null, "payment-accounts:shared-groups", () -> {
            jdbc.query("""
                    SELECT pa.provider || ':' || pa.short_code, c.code
                      FROM payment_accounts pa
                      JOIN companies c ON c.id = pa.company_id
                     WHERE pa.is_active AND pa.shared AND pa.is_default AND pa.account_type = 'PAYBILL'
                     ORDER BY 1, 2
                    """, rs -> {
                byShortCode.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                        .add(rs.getString(2).trim().toUpperCase(Locale.ROOT));
            });
            return null;
        });
        Map<String, List<String>> groups = new HashMap<>();
        byShortCode.values().stream().filter(codes -> codes.size() > 1)
                .forEach(codes -> codes.forEach(code -> groups.put(code, List.copyOf(codes))));
        return groups;
    }

    /**
     * Receipt to the company code whose payment it is, across every company; receipts of
     * system fee payments map to {@link #PLATFORM_FEE}. Receipts nobody holds are absent.
     */
    public Map<String, String> ownersOfReceipts(Collection<String> receipts) {
        if (receipts == null || receipts.isEmpty()) {
            return Map.of();
        }
        String[] list = receipts.stream().filter(r -> r != null && !r.isBlank()).distinct().toArray(String[]::new);
        if (list.length == 0) {
            return Map.of();
        }
        Map<String, String> owners = new HashMap<>();
        companyWork.callUnder(null, "payment-accounts:receipt-owners", () -> {
            jdbc.query(connection -> {
                var statement = connection.prepareStatement("""
                        SELECT tp.mpesa_receipt, upper(trim(tp.company_id))
                          FROM trigger_payments tp
                         WHERE tp.mpesa_receipt = ANY (?) AND tp.company_id IS NOT NULL
                        UNION ALL
                        SELECT pp.mpesa_receipt, upper(trim(c.code))
                          FROM pppoe_payments pp JOIN companies c ON c.id = pp.tenant_id
                         WHERE pp.mpesa_receipt = ANY (?)
                        UNION ALL
                        SELECT r.receipt, 'PLATFORM_FEE'
                          FROM platform_fee_payment_requests r
                         WHERE r.receipt = ANY (?)
                        """);
                var array = connection.createArrayOf("varchar", list);
                statement.setArray(1, array);
                statement.setArray(2, array);
                statement.setArray(3, array);
                return statement;
            }, rs -> {
                owners.putIfAbsent(rs.getString(1), rs.getString(2));
            });
            return null;
        });
        return owners;
    }
}
