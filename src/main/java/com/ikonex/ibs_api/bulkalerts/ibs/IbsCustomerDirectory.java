package com.ikonex.ibs_api.bulkalerts.ibs;

import com.ikonex.ibs_api.bulkalerts.core.spi.AlertRecipient;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads IBS people as alert recipients, read-only, with the same precedence the
 * existing SMS scheduler uses: phone from customers first then users, email from
 * users first then customers, company from users then customers. The username
 * is the realtime inbox reference.
 */
@Component
@RequiredArgsConstructor
public class IbsCustomerDirectory {

    /** Staff roles notified for COMPANY_STAFF targets (IBS: admin and management). */
    static final List<String> STAFF_ROLES = List.of("01", "02", "ADMIN");

    /** One customer row as the adapters need it. */
    public record Contact(Long userIdxno, String username, String name, String phone, String email,
                          String companyId, String accountNumber) {

        public AlertRecipient toRecipient() {
            return new AlertRecipient(name, phone, email, username,
                    accountNumber == null ? Map.of() : Map.of("accountNumber", accountNumber));
        }
    }

    static final String CUSTOMER_BY_USER = """
            SELECT u.idxno                                                   AS user_idxno,
                   u.username                                                AS username,
                   COALESCE(NULLIF(TRIM(u.full_name), ''), NULLIF(TRIM(c.full_name), ''), u.username) AS name,
                   COALESCE(NULLIF(c.phone_number, ''), NULLIF(u.phone_number, '')) AS phone,
                   COALESCE(NULLIF(u.email, ''), NULLIF(c.email, ''))        AS email,
                   COALESCE(NULLIF(u.company_id, ''), NULLIF(c.company_id, '')) AS company_id,
                   COALESCE((SELECT s.acno FROM subscribers s WHERE s.user_idxno = u.idxno
                             ORDER BY s.idxno DESC LIMIT 1), c.acno)         AS account_number
              FROM users u
              LEFT JOIN customers c ON c.username = u.username
            """;

    static final String CUSTOMER_BY_LEGACY_ID = """
            SELECT u.idxno                                                   AS user_idxno,
                   COALESCE(u.username, c.username)                          AS username,
                   COALESCE(NULLIF(TRIM(c.full_name), ''), NULLIF(TRIM(u.full_name), ''), c.username) AS name,
                   COALESCE(NULLIF(c.phone_number, ''), NULLIF(u.phone_number, '')) AS phone,
                   COALESCE(NULLIF(u.email, ''), NULLIF(c.email, ''))        AS email,
                   COALESCE(NULLIF(c.company_id, ''), NULLIF(u.company_id, '')) AS company_id,
                   c.acno                                                    AS account_number
              FROM customers c
              LEFT JOIN users u ON u.username = c.username
             WHERE c.idxno = :id
            """;

    static final String STAFF_OF_COMPANY = """
            SELECT u.idxno AS user_idxno, u.username, COALESCE(NULLIF(TRIM(u.full_name), ''), u.username) AS name,
                   NULLIF(u.phone_number, '') AS phone, NULLIF(u.email, '') AS email, u.company_id,
                   NULL AS account_number
              FROM users u
             WHERE u.company_id = :company AND u.role IN (:roles)
               AND COALESCE(u.isactive, true) AND COALESCE(u.can_login, true)
             ORDER BY u.idxno
            """;

    private static final RowMapper<Contact> CONTACT = (rs, i) -> new Contact(
            (Long) rs.getObject("user_idxno"), rs.getString("username"), rs.getString("name"),
            rs.getString("phone"), rs.getString("email"), rs.getString("company_id"), rs.getString("account_number"));

    private final NamedParameterJdbcTemplate jdbc;

    /** Customer by users.idxno (PPPoE tables' customer_idxno). */
    public Optional<Contact> byUserIdxno(Long idxno) {
        if (idxno == null) {
            return Optional.empty();
        }
        return first(CUSTOMER_BY_USER + " WHERE u.idxno = :id", new MapSqlParameterSource("id", idxno));
    }

    /** Customer by users.userid (PPPoE tables' customer_id UUID, older rows). */
    public Optional<Contact> byUserId(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return first(CUSTOMER_BY_USER + " WHERE u.userid = :id", new MapSqlParameterSource("id", userId.toString()));
    }

    /** Resolution order used by PPPoE sources: idxno first, then the UUID. */
    public Optional<Contact> customer(Long idxno, UUID userId) {
        return byUserIdxno(idxno).or(() -> byUserId(userId));
    }

    /** Customer by customers.idxno (tickets.customer_id). */
    public Optional<Contact> byLegacyCustomerId(Long customerIdxno) {
        if (customerIdxno == null) {
            return Optional.empty();
        }
        return first(CUSTOMER_BY_LEGACY_ID, new MapSqlParameterSource("id", customerIdxno));
    }

    /** Any user (staff or customer) by users.idxno, e.g. a ticket's assigned agent. */
    public Optional<Contact> user(Long idxno) {
        return byUserIdxno(idxno);
    }

    public List<AlertRecipient> staffOf(String companyId) {
        if (companyId == null) {
            return List.of();
        }
        return jdbc.query(STAFF_OF_COMPANY,
                        new MapSqlParameterSource("company", companyId).addValue("roles", STAFF_ROLES), CONTACT)
                .stream().map(Contact::toRecipient).toList();
    }

    private Optional<Contact> first(String sql, MapSqlParameterSource params) {
        return jdbc.query(sql, params, CONTACT).stream().findFirst();
    }
}
