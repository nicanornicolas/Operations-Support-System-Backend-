package com.ikonex.ibs_api.notification.promo;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Promotion campaigns, their audience and opt-outs, always for one company. */
@Repository
@RequiredArgsConstructor
public class PromoStore {

    private final JdbcTemplate jdbc;

    public record Campaign(long id, String companyId, String name, String message, String optOutLine, String status,
                           Integer recipients, String createdBy, Instant createdAt, String queuedBy, Instant queuedAt,
                           String cancelledBy, Instant cancelledAt,
                           int queued, int sent, int failed, int expired, int cancelled, String audience) {
    }

    public record OptOut(long id, String phone, String channel, String note, String createdBy, Instant createdAt) {
    }

    /**
     * Everyone the company may send a promotion to (owner, 18 Oct): its customers (PPPoE and other
     * accounts), its legacy customer register, its hotspot accounts, and every phone that paid for or
     * redeemed hotspot access, including purchases from before hotspot accounts existed. One row per
     * Kenyan mobile number, without the numbers that opted out.
     */
    private static final String AUDIENCE = """
            WITH raw AS (
                SELECT u.phone_number AS phone FROM users u
                 WHERE u.role = '05' AND u.company_id = ? AND u.deleted_at IS NULL
                UNION ALL
                SELECT c.phone_number FROM customers c WHERE c.company_id = ?
                UNION ALL
                SELECT ha.phone FROM hotspot_accounts ha WHERE ha.tenant_id = ? AND ha.status = 'ACTIVE'
                UNION ALL
                SELECT hs.payer_phone FROM hotspot_session hs
                 WHERE hs.company_id = ? AND (hs.mpesa_reference IS NOT NULL OR hs.redeemed_at IS NOT NULL)
                UNION ALL
                SELECT hs.client_phone FROM hotspot_session hs
                 WHERE hs.company_id = ? AND (hs.mpesa_reference IS NOT NULL OR hs.redeemed_at IS NOT NULL)
            ), numbers AS (
                SELECT DISTINCT %s AS phone FROM raw
            )
            SELECT phone FROM numbers n
             WHERE phone IS NOT NULL
               AND NOT EXISTS (SELECT 1 FROM sms_optouts o WHERE o.tenant_id = ? AND o.phone = n.phone)
            """.formatted(PromoText.NORMALISE_SQL.formatted("raw.phone"));

    private static Object[] audienceArgs(String companyCode, UUID tenantId) {
        return new Object[]{companyCode, companyCode, tenantId, companyCode, companyCode, tenantId};
    }

    public int audienceCount(String companyCode, UUID tenantId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM (" + AUDIENCE + ") a", Integer.class,
                audienceArgs(companyCode, tenantId));
        return n == null ? 0 : n;
    }

    public int optOutCount(UUID tenantId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM sms_optouts WHERE tenant_id = ?", Integer.class, tenantId);
        return n == null ? 0 : n;
    }

    /** The company's phone customers are told to call or WhatsApp to opt out: support phone, else contact phone. */
    public String companyOptOutPhone(String companyCode) {
        List<String> phones = jdbc.queryForList(
                "SELECT COALESCE(NULLIF(trim(support_phone), ''), NULLIF(trim(contact_phone), '')) FROM companies WHERE code = ?",
                String.class, companyCode);
        return phones.isEmpty() ? null : phones.get(0);
    }

    /** {@code audience} is the chosen part of the network as JSON; null = the whole company. */
    public long createDraft(UUID tenantId, String companyCode, String name, String message, String audience,
                            String createdBy) {
        Long id = jdbc.queryForObject("""
                INSERT INTO sms_campaigns (tenant_id, company_id, name, message, audience, created_by)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?) RETURNING id
                """, Long.class, tenantId, companyCode, name, message, audience, createdBy);
        return id == null ? 0 : id;
    }

    public void updateDraft(long id, UUID tenantId, String name, String message, String audience) {
        jdbc.update("""
                UPDATE sms_campaigns SET name = ?, message = ?, audience = CAST(? AS jsonb)
                 WHERE id = ? AND tenant_id = ? AND status = 'DRAFT' AND kind = 'PROMOTION'
                """, name, message, audience, id, tenantId);
    }

    /** How many of these numbers have not opted out. */
    public int countNotOptedOut(UUID tenantId, List<String> phones) {
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM unnest(CAST(? AS text[])) AS p(phone)
                 WHERE NOT EXISTS (SELECT 1 FROM sms_optouts o WHERE o.tenant_id = ? AND o.phone = p.phone)
                """, Integer.class, textArray(phones), tenantId);
        return n == null ? 0 : n;
    }

    /**
     * {@link #queue} for a promotion sent to a part of the network: these numbers, without the
     * ones that opted out.
     */
    public int queuePhones(long id, UUID tenantId, String companyCode, String fullText, String optOutLine,
                           String queuedBy, List<String> phones) {
        int marked = jdbc.update("""
                UPDATE sms_campaigns SET status = 'QUEUED', opt_out_line = ?, queued_by = ?, queued_at = now()
                WHERE id = ? AND tenant_id = ? AND status = 'DRAFT'
                """, optOutLine, queuedBy, id, tenantId);
        if (marked == 0) {
            return 0;
        }
        int queued = jdbc.update("""
                INSERT INTO sms_messages (tenant_id, company_id, phone_number, direction, template_code, content, status,
                                          sent_at, attempts, priority, campaign_id, dedupe_key)
                SELECT CAST(? AS uuid), ?, p.phone, 'OUTBOUND', 'PROMOTION', ?, 'QUEUED', now(), 0, 1, ?, ? || p.phone
                  FROM unnest(CAST(? AS text[])) AS p(phone)
                 WHERE NOT EXISTS (SELECT 1 FROM sms_optouts o WHERE o.tenant_id = ? AND o.phone = p.phone)
                ON CONFLICT DO NOTHING
                """, tenantId, companyCode, fullText, id, "promo:" + id + ":", textArray(phones), tenantId);
        jdbc.update("UPDATE sms_campaigns SET recipients = ? WHERE id = ?", queued, id);
        return queued;
    }

    private static String textArray(List<String> values) {
        return "{" + String.join(",", values) + "}";
    }

    /**
     * Queues the campaign for everyone in its audience, in one statement, and marks it QUEUED. The
     * dedupe key makes a second press harmless. Returns how many messages were queued; 0 when the
     * campaign was not a draft any more.
     */
    public int queue(long id, UUID tenantId, String companyCode, String fullText, String optOutLine, String queuedBy) {
        int marked = jdbc.update("""
                UPDATE sms_campaigns SET status = 'QUEUED', opt_out_line = ?, queued_by = ?, queued_at = now()
                WHERE id = ? AND tenant_id = ? AND status = 'DRAFT'
                """, optOutLine, queuedBy, id, tenantId);
        if (marked == 0) {
            return 0;
        }
        Object[] audience = audienceArgs(companyCode, tenantId);
        Object[] args = new Object[audience.length + 5];
        args[0] = tenantId;
        args[1] = companyCode;
        args[2] = fullText;
        args[3] = id;
        args[4] = "promo:" + id + ":";
        System.arraycopy(audience, 0, args, 5, audience.length);
        int queued = jdbc.update("""
                INSERT INTO sms_messages (tenant_id, company_id, phone_number, direction, template_code, content, status,
                                          sent_at, attempts, priority, campaign_id, dedupe_key)
                SELECT CAST(? AS uuid), ?, a.phone, 'OUTBOUND', 'PROMOTION', ?, 'QUEUED', now(), 0, 1, ?, ? || a.phone
                FROM (%s) a
                ON CONFLICT DO NOTHING
                """.formatted(AUDIENCE), args);
        jdbc.update("UPDATE sms_campaigns SET recipients = ? WHERE id = ?", queued, id);
        return queued;
    }

    /** Withdraws what is still waiting; messages already sent stay sent. */
    public int cancel(long id, UUID tenantId, String cancelledBy) {
        int withdrawn = jdbc.update("""
                UPDATE sms_messages SET status = 'CANCELLED', processed_at = now(),
                       last_error = 'Promotion cancelled by ' || ?
                WHERE campaign_id = ? AND tenant_id = ? AND status = 'QUEUED'
                """, cancelledBy, id, tenantId);
        jdbc.update("""
                UPDATE sms_campaigns SET status = 'CANCELLED', cancelled_by = ?, cancelled_at = now()
                WHERE id = ? AND tenant_id = ? AND status IN ('DRAFT', 'QUEUED')
                """, cancelledBy, id, tenantId);
        return withdrawn;
    }

    public List<Campaign> campaigns(UUID tenantId, Long onlyId) {
        return jdbc.query("""
                SELECT c.*,
                       count(m.id) FILTER (WHERE m.status IN ('QUEUED', 'SENDING')) AS n_queued,
                       count(m.id) FILTER (WHERE m.status = 'SENT') AS n_sent,
                       count(m.id) FILTER (WHERE m.status = 'FAILED') AS n_failed,
                       count(m.id) FILTER (WHERE m.status = 'EXPIRED') AS n_expired,
                       count(m.id) FILTER (WHERE m.status = 'CANCELLED') AS n_cancelled
                FROM sms_campaigns c
                LEFT JOIN sms_messages m ON m.campaign_id = c.id AND m.tenant_id = c.tenant_id
                WHERE c.tenant_id = ? AND c.kind = 'PROMOTION' AND (CAST(? AS bigint) IS NULL OR c.id = CAST(? AS bigint))
                GROUP BY c.id
                ORDER BY c.created_at DESC
                LIMIT 100
                """, (rs, i) -> campaign(rs), tenantId, onlyId, onlyId);
    }

    public List<OptOut> optOuts(UUID tenantId) {
        return jdbc.query("SELECT * FROM sms_optouts WHERE tenant_id = ? ORDER BY created_at DESC",
                (rs, i) -> new OptOut(rs.getLong("id"), rs.getString("phone"), rs.getString("channel"),
                        rs.getString("note"), rs.getString("created_by"), instant(rs, "created_at")), tenantId);
    }

    /**
     * Records an opt-out (a second one for the same number changes nothing) and withdraws any
     * promotion still waiting for that number. Returns the promotions withdrawn.
     */
    public int addOptOut(UUID tenantId, String companyCode, String phone, String channel, String note, String createdBy) {
        jdbc.update("""
                INSERT INTO sms_optouts (tenant_id, company_id, phone, channel, note, created_by)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (tenant_id, phone) DO NOTHING
                """, tenantId, companyCode, phone, channel, note, createdBy);
        return jdbc.update("""
                UPDATE sms_messages SET status = 'CANCELLED', processed_at = now(), last_error = 'Opted out of promotions'
                WHERE tenant_id = ? AND priority > 0 AND status = 'QUEUED' AND phone_number = ?
                """, tenantId, phone);
    }

    public int removeOptOut(UUID tenantId, long id) {
        return jdbc.update("DELETE FROM sms_optouts WHERE tenant_id = ? AND id = ?", tenantId, id);
    }

    private static Campaign campaign(ResultSet rs) throws SQLException {
        Integer recipients = rs.getInt("recipients");
        if (rs.wasNull()) recipients = null;
        return new Campaign(rs.getLong("id"), rs.getString("company_id"), rs.getString("name"), rs.getString("message"),
                rs.getString("opt_out_line"), rs.getString("status"), recipients, rs.getString("created_by"),
                instant(rs, "created_at"), rs.getString("queued_by"), instant(rs, "queued_at"),
                rs.getString("cancelled_by"), instant(rs, "cancelled_at"),
                rs.getInt("n_queued"), rs.getInt("n_sent"), rs.getInt("n_failed"), rs.getInt("n_expired"),
                rs.getInt("n_cancelled"), rs.getString("audience"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
