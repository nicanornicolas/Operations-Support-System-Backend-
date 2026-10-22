package com.ikonex.ibs_api.analytics.report;

import com.ikonex.ibs_api.radius.RadacctByteMath;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads for the analytics report (period, router and company scoped).
 * <p>
 * Definitions, shared with the admin dashboard so the screens agree:
 * <ul>
 *   <li><b>Revenue</b> is general-ledger revenue: credits to 4xxx accounts (credit-normal,
 *       so revenue = -SUM(amount)); refunds debit the same accounts and so reduce it.</li>
 *   <li><b>Payments</b> are money received: PPPoE payments COMPLETED, hotspot/TV payments
 *       COMPLETED or PAID_*. Pending, failed and cancelled prompts are never payments.</li>
 *   <li><b>Router</b> is network_device.id: the id ledger postings and hotspot payments
 *       carry as router_id, PPPoE accounts as network_device_id, hotspot sessions as
 *       device_id. RADIUS sessions reach it through the NAS address.</li>
 *   <li><b>A customer</b> is a PPPoE account, or for hotspot a phone number (its last nine
 *       digits; the device MAC when there is no phone). Hotspot customers leave this class
 *       only as a hash or a masked number, never the number itself.</li>
 *   <li><b>A session's traffic</b> is counted in the bucket the session started in, in full
 *       (RADIUS counters are cumulative per session).</li>
 * </ul>
 * Time: [from, to) in Africa/Nairobi wall-clock, as the columns are stored; chart buckets
 * are cut in the company's time zone. A null company means all companies.
 */
@Repository
public class AnalyticsReportRepository {

    /** 4700 is the platform's own system fee income: never part of a company's, or all companies', revenue. */

    private static final String REVENUE_CODE =
            "((ap.account_code LIKE '4%' AND ap.account_code <> '4700') OR ap.account_code IN ('HOTSPOT_REVENUE', 'PPPOE_REVENUE'))";
    private static final String EXPENSE_CODE =
            "(ap.account_code LIKE '5%' OR ap.account_code LIKE '6%' OR ap.account_code LIKE '7%' "
                    + "OR ap.account_code = 'BAD_DEBT_EXPENSE')";
    /** First match wins, as in AccountingService's chart of accounts. */
    private static final String REVENUE_BUCKET = """
            CASE WHEN ap.account_code = '4130' OR UPPER(COALESCE(ap.service_type, '')) = 'TV' THEN 'TV'
                 WHEN ap.account_code IN ('4200', 'PPPOE_REVENUE') THEN 'PPPOE'
                 WHEN ap.account_code IN ('4100', 'HOTSPOT_REVENUE') THEN 'HOTSPOT'
                 ELSE 'OTHER' END""";
    private static final String TRIGGER_PAID = "(tp.status = 'COMPLETED' OR tp.status LIKE 'PAID%')";
    private static final String MPESA_MODES = "('m-pesa', 'mpesa', 'm_pesa')";
    private static final String NO_SCOPE = "CAST(:scope AS varchar) IS NULL";
    private static final String NO_ROUTER = "CAST(:router AS bigint) IS NULL";
    /** A prompt still unanswered after this long has expired on the phone. */
    private static final int PROMPT_EXPIRY_MINUTES = 15;
    /** An open session is online while the router reported it within this long. */
    private static final int ONLINE_WITHIN_MINUTES = 15;
    public static final int HOTSPOT_EXPIRED_WINDOW_DAYS = 30;

    /** Sessions that someone actually used or paid for; vouchers nobody redeemed are not customers. */
    private static final String HS_USED = "(hs.session_status IN ('ACTIVE', 'EXPIRED', 'DISCONNECTED', 'PAUSED') "
            + "AND NOT (hs.session_status = 'ACTIVE' AND hs.redeemed_at IS NULL))";
    private static final String HS_LIVE = "(hs.session_status = 'ACTIVE' AND hs.redeemed_at IS NOT NULL "
            + "AND hs.paused_at IS NULL AND (hs.expires_at IS NULL OR hs.expires_at > :now))";
    private static final String HS_PAUSED = "(hs.paused_at IS NOT NULL AND hs.session_status IN ('ACTIVE', 'PAUSED'))";

    private static String phone9(String column) {
        return "RIGHT(regexp_replace(COALESCE(" + column + ", ''), '[^0-9]', '', 'g'), 9)";
    }

    private static final String HS_PHONE9 = phone9("COALESCE(NULLIF(hs.payer_phone, ''), hs.client_phone)");
    private static final String HS_IDENT = "('H:' || md5(COALESCE(hs.company_id, '') || ':' || COALESCE(NULLIF("
            + HS_PHONE9 + ", ''), UPPER(hs.mac_address), CAST(hs.id AS varchar))))";
    private static final String TP_PHONE9 = phone9("tp.customer_number");
    private static final String TP_IDENT = "('H:' || md5(COALESCE(tp.company_id, '') || ':' || COALESCE(NULLIF("
            + TP_PHONE9 + ", ''), UPPER(tp.mac_address), CAST(tp.id AS varchar))))";

    /** A timestamp column (stored as Nairobi wall-clock) in the company's time zone. */
    private static String local(String column) {
        return "((" + column + " AT TIME ZONE 'Africa/Nairobi') AT TIME ZONE :tz)";
    }

    private static String masked(String phone9) {
        return "CASE WHEN LENGTH(" + phone9 + ") = 9 THEN '0' || LEFT(" + phone9 + ", 2) || '****' || RIGHT("
                + phone9 + ", 3) ELSE NULL END";
    }

    /** Money received in [from, to), one row per payment. */
    private static final String PAY = """
            pay AS (
                SELECT 'PPPOE' AS service,
                       pp.amount AS amount,
                       pp.created_at AS paid_at,
                       CASE WHEN LOWER(COALESCE(pp.payment_channel, 'mpesa')) IN %1$s THEN 'MOBILE_MONEY'
                            WHEN LOWER(pp.payment_channel) = 'cash' THEN 'CASH'
                            WHEN LOWER(pp.payment_channel) = 'bank' THEN 'BANK'
                            ELSE 'OTHER' END AS method,
                       'P:' || CAST(pa.id AS varchar) AS customer_key,
                       COALESCE(NULLIF(u.full_name, ''), pa.username) AS customer_name,
                       CAST(NULL AS varchar) AS phone9,
                       'P:' || CAST(pkg.id AS varchar) AS package_key,
                       pkg.name AS package_name
                FROM pppoe_payments pp
                JOIN pppoe_accounts pa ON pa.id = pp.account_id
                LEFT JOIN users u ON u.idxno = pa.customer_idxno
                LEFT JOIN pppoe_subscriptions ps ON ps.id = pp.subscription_id
                LEFT JOIN pppoe_packages pkg ON pkg.id = ps.package_id
                WHERE pp.status = 'COMPLETED'
                  AND pp.created_at >= :from AND pp.created_at < :to
                  AND (%2$s OR pa.company_id = CAST(:scope AS varchar))
                  AND (%3$s OR pa.network_device_id = CAST(:router AS bigint))
                UNION ALL
                SELECT CASE WHEN UPPER(COALESCE(np.package_category, tp.package_category, '')) = 'TV'
                                 OR UPPER(COALESCE(np.service_type, '')) = 'TV' THEN 'TV'
                            ELSE 'HOTSPOT' END,
                       COALESCE(tp.amount, np.price, 0),
                       tp.datecreated,
                       CASE WHEN LOWER(COALESCE(tp.paymentmode, 'mpesa')) IN %1$s THEN 'MOBILE_MONEY'
                            ELSE 'OTHER' END,
                       %4$s,
                       CAST(NULL AS varchar),
                       NULLIF(%5$s, ''),
                       'H:' || COALESCE(CAST(tp.package_id AS varchar), tp.package_name),
                       COALESCE(NULLIF(tp.package_name, ''), np.package_name)
                FROM trigger_payments tp
                LEFT JOIN net_packages np ON np.idxno = tp.package_id
                WHERE %6$s
                  AND tp.datecreated >= :from AND tp.datecreated < :to
                  AND (%2$s OR tp.company_id = CAST(:scope AS varchar))
                  AND (%3$s OR tp.router_id = CAST(:router AS bigint))
            )""".formatted(MPESA_MODES, NO_SCOPE, NO_ROUTER, TP_IDENT, TP_PHONE9, TRIGGER_PAID);

    /** RADIUS sessions that started in the range. */
    private static final String STARTED = "ra.acctstarttime >= :from AND ra.acctstarttime < :to";
    /** RADIUS sessions that were open at any time in the range; a session with no Stop ends at its last report. */
    private static final String OVERLAPPING = "ra.acctstarttime < :to "
            + "AND COALESCE(ra.acctstoptime, ra.acctupdatetime, ra.acctstarttime) >= :from";

    private static String sess(String timePredicate) {
        return """
                sess AS (
                    SELECT ra.radacctid,
                           ra.username,
                           ra.callingstationid,
                           ra.acctstarttime AS started_at,
                           COALESCE(ra.acctstoptime, ra.acctupdatetime, ra.acctstarttime) AS ended_at,
                           ra.acctstoptime IS NULL AS is_open,
                           ra.acctsessiontime AS seconds,
                           %1$s AS up_bytes,
                           %2$s AS down_bytes,
                           pa.id AS account_id,
                           pa.customer_idxno AS customer_idxno,
                           nd.id AS device_id,
                           nd.name AS device_name
                    FROM radacct ra
                    LEFT JOIN pppoe_accounts pa ON pa.username = ra.username
                    LEFT JOIN LATERAL (
                        SELECT nd0.id, nd0.name, nd0.company_id
                        FROM network_device nd0
                        WHERE nd0.id = pa.network_device_id
                           OR split_part(CAST(ra.nasipaddress AS varchar), '/', 1) = nd0.vpn_ip
                           OR split_part(CAST(ra.nasipaddress AS varchar), '/', 1) = split_part(nd0.ip_address, '/', 1)
                        ORDER BY CASE WHEN nd0.id = pa.network_device_id THEN 0 ELSE 1 END, nd0.id
                        LIMIT 1
                    ) nd ON true
                    WHERE %3$s
                      AND (%4$s OR COALESCE(pa.company_id, nd.company_id) = CAST(:scope AS varchar))
                      AND (%5$s OR nd.id = CAST(:router AS bigint))
                )""".formatted(RadacctByteMath.INPUT_TOTAL_PG, RadacctByteMath.OUTPUT_TOTAL_PG, timePredicate,
                NO_SCOPE, NO_ROUTER);
    }

    /** {@link #sess} with each session's plan and, for hotspot, the customer behind the voucher or device. */
    private static final String SESS_WHO = """
            who AS (
                SELECT s.*,
                       pk.id AS pppoe_package_id,
                       pk.name AS pppoe_package_name,
                       h.package_id AS hotspot_package_id,
                       h.package_name AS hotspot_package_name,
                       h.ident AS hotspot_ident,
                       h.phone9 AS hotspot_phone9,
                       COALESCE(NULLIF(u.full_name, ''), s.username) AS account_name
                FROM sess s
                LEFT JOIN users u ON u.idxno = s.customer_idxno
                LEFT JOIN LATERAL (
                    SELECT pkg.id, pkg.name
                    FROM pppoe_subscriptions ps
                    JOIN pppoe_packages pkg ON pkg.id = ps.package_id
                    WHERE ps.account_id = s.account_id
                    ORDER BY (ps.start_date <= CAST(s.started_at AS date)) DESC, ps.start_date DESC
                    LIMIT 1
                ) pk ON true
                LEFT JOIN LATERAL (
                    SELECT hs.package_id, hs.package_name, %1$s AS ident, NULLIF(%2$s, '') AS phone9
                    FROM hotspot_session hs
                    WHERE s.account_id IS NULL
                      AND (hs.voucher_code = s.username
                           OR hs.mac_address = ANY (ARRAY[s.username, s.callingstationid,
                                                          UPPER(s.callingstationid), LOWER(s.callingstationid)]))
                    ORDER BY (hs.created_at <= s.started_at) DESC, hs.created_at DESC
                    LIMIT 1
                ) h ON true
            )""".formatted(HS_IDENT, HS_PHONE9);

    private final NamedParameterJdbcTemplate jdbc;

    public AnalyticsReportRepository(JdbcTemplate jdbcTemplate) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbcTemplate);
    }

    private static MapSqlParameterSource params(AnalyticsQuery q) {
        return new MapSqlParameterSource()
                .addValue("scope", q.companyCode())
                .addValue("router", q.routerId())
                .addValue("from", q.fromTs())
                .addValue("to", q.toTs())
                .addValue("now", q.nowTs())
                .addValue("today", Date.valueOf(q.today()))
                .addValue("fromDate", Date.valueOf(q.from()))
                .addValue("toDate", Date.valueOf(q.to()))
                .addValue("tz", q.zone().getId())
                .addValue("unit", q.interval().unit);
    }

    // ------------------------------------------------------------------ records

    public record Amount(BigDecimal amount, long count) {
    }

    public record RevenueTotals(BigDecimal revenue, Map<String, Amount> byBucket, BigDecimal expenses) {
    }

    public record CodeAmount(String code, BigDecimal amount, long count) {
    }

    public record HeatCell(int isoWeekday, int hour, long count, BigDecimal amount) {
    }

    public record PackageRow(String key, String name, String service, BigDecimal amount, long payments,
                             long customers, BigDecimal totalAmount) {
    }

    public record CustomerRow(String key, String name, String service, String maskedPhone, BigDecimal amount,
                              long payments) {
    }

    public record Overdue(BigDecimal amount, long invoices) {
    }

    public record Payers(BigDecimal amount, long payments, long customers, long repeatCustomers) {
    }

    public record Lifecycle(long pppoeActive, long pppoePaused, long pppoeExpired,
                            long hotspotActive, long hotspotPaused, long hotspotExpired) {
    }

    public record Expiring(long within7, long within14, long within30) {
    }

    public record Traffic(long uploadBytes, long downloadBytes, long sessions) {
    }

    public record SessionTotals(long sessions, Long averageSeconds, long uploadBytes, long downloadBytes) {
    }

    public record PlanUsage(String key, String name, String service, long bytes) {
    }

    public record Talker(String key, String name, String service, String routerName, long bytes, long sessions) {
    }

    public record TrafficHeat(List<HeatCell> cells, long sessions) {
    }

    public record Downtime(long routerIdxno, Long deviceId, String name, long seconds, long outages, boolean ongoing) {
    }

    public record RouterRow(long deviceId, String name, Boolean online, LocalDateTime lastSeenAt, long subscribers,
                            long sessions, long bytes) {
    }

    // ------------------------------------------------------------------ revenue

    private static String serviceClause(AnalyticsQuery.Service service) {
        return switch (service) {
            case ALL -> "";
            // TV is sold through the hotspot portal and is reported with it, as in the fee terms
            case HOTSPOT -> " AND " + REVENUE_BUCKET + " IN ('HOTSPOT', 'TV')";
            case PPPOE -> " AND " + REVENUE_BUCKET + " = 'PPPOE'";
        };
    }

    private static final String AP_WHERE = """
            ap.occurred_at >= :from AND ap.occurred_at < :to
              AND (%s OR ap.company_id = CAST(:scope AS varchar))
              AND (%s OR ap.router_id = CAST(:router AS bigint))""".formatted(NO_SCOPE, NO_ROUTER);

    /** GL revenue per chart bucket, for the query's dates; only buckets with postings are returned. */
    public Map<LocalDateTime, Amount> revenueSeries(AnalyticsQuery q, AnalyticsQuery.Service service) {
        Map<LocalDateTime, Amount> out = new HashMap<>();
        jdbc.query("""
                SELECT date_trunc(CAST(:unit AS text), %s) AS bucket, -SUM(ap.amount) AS amount, COUNT(*) AS postings
                FROM account_postings ap
                WHERE %s AND %s%s
                GROUP BY 1
                """.formatted(local("ap.occurred_at"), REVENUE_CODE, AP_WHERE, serviceClause(service)), params(q),
                rs -> {
                    out.put(rs.getTimestamp("bucket").toLocalDateTime(),
                            new Amount(money(rs.getBigDecimal("amount")), rs.getLong("postings")));
                });
        return out;
    }

    /** GL expenses per chart bucket. */
    public Map<LocalDateTime, BigDecimal> expenseSeries(AnalyticsQuery q) {
        Map<LocalDateTime, BigDecimal> out = new HashMap<>();
        jdbc.query("""
                SELECT date_trunc(CAST(:unit AS text), %s) AS bucket, SUM(ap.amount) AS amount
                FROM account_postings ap
                WHERE %s AND %s
                GROUP BY 1
                """.formatted(local("ap.occurred_at"), EXPENSE_CODE, AP_WHERE), params(q),
                rs -> {
                    out.put(rs.getTimestamp("bucket").toLocalDateTime(), money(rs.getBigDecimal("amount")));
                });
        return out;
    }

    /** GL revenue (total and per service bucket) and expenses for the query's dates. */
    public RevenueTotals revenueTotals(AnalyticsQuery q) {
        Map<String, Amount> buckets = new LinkedHashMap<>();
        for (String code : List.of("HOTSPOT", "PPPOE", "TV", "OTHER")) {
            buckets.put(code, new Amount(money(null), 0));
        }
        BigDecimal[] totals = {money(null), money(null)};
        jdbc.query("""
                SELECT CASE WHEN %1$s THEN %2$s ELSE 'EXPENSE' END AS bucket,
                       SUM(ap.amount) AS amount, COUNT(*) AS postings
                FROM account_postings ap
                WHERE (%1$s OR %3$s) AND %4$s
                GROUP BY 1
                """.formatted(REVENUE_CODE, REVENUE_BUCKET, EXPENSE_CODE, AP_WHERE), params(q),
                rs -> {
                    String bucket = rs.getString("bucket");
                    BigDecimal amount = rs.getBigDecimal("amount");
                    if ("EXPENSE".equals(bucket)) {
                        totals[1] = money(amount);
                    } else {
                        BigDecimal revenue = money(amount.negate());
                        buckets.put(bucket, new Amount(revenue, rs.getLong("postings")));
                        totals[0] = totals[0].add(revenue);
                    }
                });
        return new RevenueTotals(totals[0], buckets, totals[1]);
    }

    /** GL revenue per router (network_device.id); key null = postings that name no router. */
    public Map<Long, BigDecimal> revenueByRouter(AnalyticsQuery q) {
        Map<Long, BigDecimal> out = new HashMap<>();
        jdbc.query("""
                SELECT ap.router_id, -SUM(ap.amount) AS revenue
                FROM account_postings ap
                WHERE %s AND %s
                GROUP BY ap.router_id
                """.formatted(REVENUE_CODE, AP_WHERE), params(q),
                rs -> {
                    long id = rs.getLong("router_id");
                    out.put(rs.wasNull() ? null : id, money(rs.getBigDecimal("revenue")));
                });
        return out;
    }

    /**
     * Money received by method: MOBILE_MONEY, CASH, BANK, OTHER from the payment tables,
     * VOUCHER from ledger revenue posted for vouchers sold by hand (no payment row exists).
     */
    public List<CodeAmount> paymentMethods(AnalyticsQuery q) {
        return jdbc.query("""
                WITH %s
                SELECT method AS code, COALESCE(SUM(amount), 0) AS amount, COUNT(*) AS payments
                FROM pay GROUP BY method
                UNION ALL
                SELECT 'VOUCHER', COALESCE(-SUM(ap.amount), 0), COUNT(*)
                FROM account_postings ap
                WHERE %s AND ap.source_type LIKE '%%VOUCHER%%' AND %s
                HAVING COUNT(*) > 0
                """.formatted(PAY, REVENUE_CODE, AP_WHERE), params(q),
                (rs, i) -> new CodeAmount(rs.getString("code"), money(rs.getBigDecimal("amount")), rs.getLong("payments")));
    }

    /**
     * Every M-Pesa prompt sent in the range by how it ended: PAID, CANCELLED (by the
     * customer), TIMED_OUT (no answer), FAILED (rejected by M-Pesa or never sent),
     * EXPIRED (still unanswered after 15 minutes), IN_PROGRESS. A prompt with no stored
     * amount is valued at its package price.
     */
    public List<CodeAmount> mpesaPrompts(AnalyticsQuery q) {
        return jdbc.query("""
                WITH prompts AS (
                    SELECT COALESCE(tp.amount, np.price, 0) AS amount,
                           CASE WHEN %1$s THEN 'PAID'
                                WHEN tp.status ILIKE '%%cancel%%' THEN 'CANCELLED'
                                WHEN tp.status ILIKE '%%no response%%' OR tp.status ILIKE '%%timeout%%'
                                     OR tp.status ILIKE '%%cannot be reached%%' THEN 'TIMED_OUT'
                                WHEN tp.status LIKE 'FAILED%%' OR tp.status = 'INITIATION_FAILED' THEN 'FAILED'
                                WHEN tp.datecreated < :now - MAKE_INTERVAL(mins => %2$d) THEN 'EXPIRED'
                                ELSE 'IN_PROGRESS' END AS outcome
                    FROM trigger_payments tp
                    LEFT JOIN net_packages np ON np.idxno = tp.package_id
                    WHERE LOWER(COALESCE(tp.paymentmode, 'mpesa')) IN %3$s
                      AND tp.datecreated >= :from AND tp.datecreated < :to
                      AND (%4$s OR tp.company_id = CAST(:scope AS varchar))
                      AND (%5$s OR tp.router_id = CAST(:router AS bigint))
                    UNION ALL
                    SELECT COALESCE(pp.amount, 0),
                           CASE pp.status WHEN 'COMPLETED' THEN 'PAID'
                                          WHEN 'CANCELLED' THEN 'CANCELLED'
                                          WHEN 'FAILED' THEN 'FAILED'
                                          ELSE CASE WHEN pp.created_at < :now - MAKE_INTERVAL(mins => %2$d)
                                                    THEN 'EXPIRED' ELSE 'IN_PROGRESS' END END
                    FROM pppoe_payments pp
                    JOIN pppoe_accounts pa ON pa.id = pp.account_id
                    WHERE LOWER(COALESCE(pp.payment_channel, 'mpesa')) IN %3$s
                      AND pp.created_at >= :from AND pp.created_at < :to
                      AND (%4$s OR pa.company_id = CAST(:scope AS varchar))
                      AND (%5$s OR pa.network_device_id = CAST(:router AS bigint))
                )
                SELECT outcome AS code, COALESCE(SUM(amount), 0) AS amount, COUNT(*) AS prompts
                FROM prompts GROUP BY outcome
                """.formatted(TRIGGER_PAID, PROMPT_EXPIRY_MINUTES, MPESA_MODES, NO_SCOPE, NO_ROUTER), params(q),
                (rs, i) -> new CodeAmount(rs.getString("code"), money(rs.getBigDecimal("amount")), rs.getLong("prompts")));
    }

    /** Payments received by ISO weekday (1 = Monday) and hour of day, company time. Only cells with payments. */
    public List<HeatCell> paymentHeatmap(AnalyticsQuery q) {
        return jdbc.query("""
                WITH %s
                SELECT CAST(EXTRACT(ISODOW FROM %s) AS int) AS dow,
                       CAST(EXTRACT(HOUR FROM %s) AS int) AS hr,
                       COUNT(*) AS payments, COALESCE(SUM(amount), 0) AS amount
                FROM pay GROUP BY 1, 2
                """.formatted(PAY, local("paid_at"), local("paid_at")), params(q),
                (rs, i) -> new HeatCell(rs.getInt("dow"), rs.getInt("hr"), rs.getLong("payments"),
                        money(rs.getBigDecimal("amount"))));
    }

    /**
     * Packages by money received. A payment whose package is gone or was never recorded
     * is grouped under key null. totalAmount is the sum over every package, for shares.
     */
    public List<PackageRow> topPackages(AnalyticsQuery q, int limit) {
        return jdbc.query("""
                WITH %s
                SELECT package_key, MAX(package_name) AS package_name, MAX(service) AS service,
                       SUM(amount) AS amount, COUNT(*) AS payments, COUNT(DISTINCT customer_key) AS customers,
                       SUM(SUM(amount)) OVER () AS total_amount
                FROM pay
                GROUP BY package_key
                ORDER BY SUM(amount) DESC, MAX(package_name) ASC NULLS LAST
                LIMIT :limit
                """.formatted(PAY), params(q).addValue("limit", limit),
                (rs, i) -> new PackageRow(rs.getString("package_key"), rs.getString("package_name"),
                        rs.getString("service"), money(rs.getBigDecimal("amount")), rs.getLong("payments"),
                        rs.getLong("customers"), money(rs.getBigDecimal("total_amount"))));
    }

    /** Customers by money received. Hotspot customers carry a masked number only. */
    public List<CustomerRow> topCustomers(AnalyticsQuery q, int limit) {
        return jdbc.query("""
                WITH %s
                SELECT customer_key, MAX(customer_name) AS customer_name, MAX(service) AS service,
                       MAX(%s) AS masked_phone, SUM(amount) AS amount, COUNT(*) AS payments
                FROM pay
                GROUP BY customer_key
                ORDER BY SUM(amount) DESC, customer_key ASC
                LIMIT :limit
                """.formatted(PAY, masked("phone9")), params(q).addValue("limit", limit),
                (rs, i) -> new CustomerRow(rs.getString("customer_key"), rs.getString("customer_name"),
                        rs.getString("service"), rs.getString("masked_phone"), money(rs.getBigDecimal("amount")),
                        rs.getLong("payments")));
    }

    /** Paying customers in the range: money, payments, customers, and customers who paid more than once. */
    public Payers payers(AnalyticsQuery q) {
        return jdbc.queryForObject("""
                WITH %s, per AS (
                    SELECT customer_key, SUM(amount) AS amount, COUNT(*) AS payments FROM pay GROUP BY customer_key
                )
                SELECT COALESCE(SUM(amount), 0) AS amount, COALESCE(SUM(payments), 0) AS payments,
                       COUNT(*) AS customers, COUNT(*) FILTER (WHERE payments > 1) AS repeat_customers
                FROM per
                """.formatted(PAY), params(q),
                (rs, i) -> new Payers(money(rs.getBigDecimal("amount")), rs.getLong("payments"),
                        rs.getLong("customers"), rs.getLong("repeat_customers")));
    }

    /** Open invoices past their due date, as of today: a current balance, not a period measure. */
    public Overdue overdue(AnalyticsQuery q) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(i.amount), 0) AS amount, COUNT(*) AS invoices
                FROM invoices i
                WHERE UPPER(i.status) IN ('UNPAID', 'PENDING', 'OVERDUE')
                  AND i.due_date < :today
                  AND (%s OR i.company_id = CAST(:scope AS varchar))
                  AND (%s OR EXISTS (SELECT 1 FROM pppoe_subscriptions ps
                                     JOIN pppoe_accounts pa ON pa.id = ps.account_id
                                     WHERE ps.id = i.subscription_id
                                       AND pa.network_device_id = CAST(:router AS bigint)))
                """.formatted(NO_SCOPE, NO_ROUTER), params(q),
                (rs, i) -> new Overdue(money(rs.getBigDecimal("amount")), rs.getLong("invoices")));
    }

    // -------------------------------------------------------------- subscribers

    /**
     * New subscribers per chart bucket: PPPoE accounts by the day they were created, and
     * hotspot customers by the first session they ever used.
     */
    public Map<LocalDateTime, Long> newSubscriberSeries(AnalyticsQuery q) {
        Map<LocalDateTime, Long> out = new HashMap<>();
        jdbc.query("""
                WITH ev AS (
                    SELECT pa.created_at AS at
                    FROM pppoe_accounts pa
                    WHERE pa.created_at >= :from AND pa.created_at < :to
                      AND (%1$s OR pa.company_id = CAST(:scope AS varchar))
                      AND (%2$s OR pa.network_device_id = CAST(:router AS bigint))
                    UNION ALL
                    SELECT f.first_at
                    FROM (
                        SELECT %3$s AS ident, MIN(hs.created_at) AS first_at
                        FROM hotspot_session hs
                        WHERE %4$s
                          AND (%1$s OR hs.company_id = CAST(:scope AS varchar))
                          AND (%2$s OR hs.device_id = CAST(:router AS bigint))
                        GROUP BY 1
                    ) f
                    WHERE f.first_at >= :from AND f.first_at < :to
                )
                SELECT date_trunc(CAST(:unit AS text), %5$s) AS bucket, COUNT(*) AS joined
                FROM ev GROUP BY 1
                """.formatted(NO_SCOPE, NO_ROUTER, HS_IDENT, HS_USED, local("at")), params(q),
                rs -> {
                    out.put(rs.getTimestamp("bucket").toLocalDateTime(), rs.getLong("joined"));
                });
        return out;
    }

    /**
     * Subscribers by state, now. PPPoE account: ACTIVE with a running subscription,
     * PAUSED with a paused one, otherwise EXPIRED. Hotspot customer: ACTIVE with a
     * redeemed session that has not run out, PAUSED with a paused one, EXPIRED when their
     * last session ended in the past 30 days. Each subscriber is counted once.
     */
    public Lifecycle lifecycle(AnalyticsQuery q) {
        return jdbc.queryForObject("""
                WITH acct AS (
                    SELECT pa.id,
                           BOOL_OR(ps.status = 'ACTIVE' AND COALESCE(ps.is_active, TRUE) AND ps.paused_at IS NULL
                                   AND ps.expiry_date >= :today) AS active,
                           BOOL_OR(ps.paused_at IS NOT NULL AND ps.status IN ('ACTIVE', 'SUSPENDED')) AS paused
                    FROM pppoe_accounts pa
                    LEFT JOIN pppoe_subscriptions ps ON ps.account_id = pa.id
                    WHERE (%1$s OR pa.company_id = CAST(:scope AS varchar))
                      AND (%2$s OR pa.network_device_id = CAST(:router AS bigint))
                    GROUP BY pa.id
                ), hot AS (
                    SELECT %3$s AS ident,
                           BOOL_OR(%4$s) AS active,
                           BOOL_OR(%5$s) AS paused,
                           MAX(COALESCE(hs.expires_at, hs.ended_at, hs.created_at)) AS last_end
                    FROM hotspot_session hs
                    WHERE %6$s
                      AND (%1$s OR hs.company_id = CAST(:scope AS varchar))
                      AND (%2$s OR hs.device_id = CAST(:router AS bigint))
                    GROUP BY 1
                )
                SELECT (SELECT COUNT(*) FROM acct WHERE COALESCE(active, FALSE)) AS pppoe_active,
                       (SELECT COUNT(*) FROM acct WHERE NOT COALESCE(active, FALSE) AND COALESCE(paused, FALSE)) AS pppoe_paused,
                       (SELECT COUNT(*) FROM acct WHERE NOT COALESCE(active, FALSE) AND NOT COALESCE(paused, FALSE)) AS pppoe_expired,
                       (SELECT COUNT(*) FROM hot WHERE active) AS hotspot_active,
                       (SELECT COUNT(*) FROM hot WHERE NOT active AND paused) AS hotspot_paused,
                       (SELECT COUNT(*) FROM hot WHERE NOT active AND NOT paused
                           AND last_end >= :now - MAKE_INTERVAL(days => %7$d)) AS hotspot_expired
                """.formatted(NO_SCOPE, NO_ROUTER, HS_IDENT, HS_LIVE, HS_PAUSED, HS_USED, HOTSPOT_EXPIRED_WINDOW_DAYS),
                params(q),
                (rs, i) -> new Lifecycle(rs.getLong("pppoe_active"), rs.getLong("pppoe_paused"),
                        rs.getLong("pppoe_expired"), rs.getLong("hotspot_active"), rs.getLong("hotspot_paused"),
                        rs.getLong("hotspot_expired")));
    }

    /** Active subscribers whose plan runs out within 7, 14 and 30 days from now. Cumulative. */
    public Expiring expiring(AnalyticsQuery q) {
        return jdbc.queryForObject("""
                WITH ends AS (
                    SELECT CAST(MAX(ps.expiry_date) + 1 AS timestamp) AS ends_at
                    FROM pppoe_subscriptions ps
                    JOIN pppoe_accounts pa ON pa.id = ps.account_id
                    WHERE ps.status = 'ACTIVE' AND COALESCE(ps.is_active, TRUE) AND ps.paused_at IS NULL
                      AND ps.expiry_date >= :today
                      AND (%1$s OR pa.company_id = CAST(:scope AS varchar))
                      AND (%2$s OR pa.network_device_id = CAST(:router AS bigint))
                    GROUP BY pa.id
                    UNION ALL
                    SELECT MAX(hs.expires_at)
                    FROM hotspot_session hs
                    WHERE %3$s AND hs.expires_at IS NOT NULL
                      AND (%1$s OR hs.company_id = CAST(:scope AS varchar))
                      AND (%2$s OR hs.device_id = CAST(:router AS bigint))
                    GROUP BY %4$s
                )
                SELECT COUNT(*) FILTER (WHERE ends_at <= :now + INTERVAL '7 days') AS d7,
                       COUNT(*) FILTER (WHERE ends_at <= :now + INTERVAL '14 days') AS d14,
                       COUNT(*) FILTER (WHERE ends_at <= :now + INTERVAL '30 days') AS d30
                FROM ends
                """.formatted(NO_SCOPE, NO_ROUTER, HS_LIVE, HS_IDENT), params(q),
                (rs, i) -> new Expiring(rs.getLong("d7"), rs.getLong("d14"), rs.getLong("d30")));
    }

    /**
     * Plans that ran out in the range, by how soon the same customer bought again:
     * BEFORE_EXPIRY, WITHIN_1_DAY, WITHIN_3_DAYS, WITHIN_7_DAYS, WITHIN_30_DAYS, LATER,
     * NOT_RENEWED. A PPPoE plan runs out at the end of its expiry date; a hotspot plan at
     * expires_at. "Bought again" is that customer's next plan after the one that ran out.
     */
    public List<CodeAmount> renewals(AnalyticsQuery q) {
        return jdbc.query("""
                WITH plans AS (
                    SELECT 'P:' || CAST(ps.account_id AS varchar) AS ident,
                           ps.created_at AS bought_at,
                           CAST(ps.expiry_date + 1 AS timestamp) AS ran_out_at
                    FROM pppoe_subscriptions ps
                    JOIN pppoe_accounts pa ON pa.id = ps.account_id
                    WHERE (%1$s OR pa.company_id = CAST(:scope AS varchar))
                      AND (%2$s OR pa.network_device_id = CAST(:router AS bigint))
                    UNION ALL
                    SELECT %3$s, hs.created_at, hs.expires_at
                    FROM hotspot_session hs
                    WHERE %4$s AND hs.expires_at IS NOT NULL
                      AND (%1$s OR hs.company_id = CAST(:scope AS varchar))
                      AND (%2$s OR hs.device_id = CAST(:router AS bigint))
                ), next_buy AS (
                    -- One sorted pass per customer: the earliest later purchase, one at the same moment
                    -- excluded (EXCLUDE GROUP). The per-plan subquery this replaces scanned every plan
                    -- for each one that ran out: 20.6 s on 21 Oct for "All companies".
                    SELECT ident, ran_out_at,
                           MIN(bought_at) OVER (PARTITION BY ident ORDER BY bought_at
                                                RANGE BETWEEN CURRENT ROW AND UNBOUNDED FOLLOWING
                                                EXCLUDE GROUP) AS next_at
                    FROM plans
                ), ran_out AS (
                    SELECT ident, ran_out_at, next_at
                    FROM next_buy
                    WHERE ran_out_at >= :from AND ran_out_at < :to AND ran_out_at <= :now
                )
                SELECT CASE WHEN next_at IS NULL THEN 'NOT_RENEWED'
                            WHEN next_at <= ran_out_at THEN 'BEFORE_EXPIRY'
                            WHEN next_at <= ran_out_at + INTERVAL '1 day' THEN 'WITHIN_1_DAY'
                            WHEN next_at <= ran_out_at + INTERVAL '3 days' THEN 'WITHIN_3_DAYS'
                            WHEN next_at <= ran_out_at + INTERVAL '7 days' THEN 'WITHIN_7_DAYS'
                            WHEN next_at <= ran_out_at + INTERVAL '30 days' THEN 'WITHIN_30_DAYS'
                            ELSE 'LATER' END AS code,
                       COUNT(*) AS plans
                FROM ran_out GROUP BY 1
                """.formatted(NO_SCOPE, NO_ROUTER, HS_IDENT, HS_USED), params(q),
                (rs, i) -> new CodeAmount(rs.getString("code"), null, rs.getLong("plans")));
    }

    // ------------------------------------------------------------------ network

    /** Sessions started in the range: count, mean reported duration, and traffic. */
    public SessionTotals sessionTotals(AnalyticsQuery q) {
        return jdbc.queryForObject("""
                WITH %s
                SELECT COUNT(*) AS sessions,
                       CAST(ROUND(AVG(seconds) FILTER (WHERE seconds IS NOT NULL AND seconds > 0)) AS bigint) AS avg_seconds,
                       COALESCE(SUM(up_bytes), 0) AS up_bytes, COALESCE(SUM(down_bytes), 0) AS down_bytes
                FROM sess
                """.formatted(sess(STARTED)), params(q),
                (rs, i) -> {
                    long avg = rs.getLong("avg_seconds");
                    Long average = rs.wasNull() ? null : avg;
                    return new SessionTotals(rs.getLong("sessions"), average,
                            rs.getLong("up_bytes"), rs.getLong("down_bytes"));
                });
    }

    /** Traffic and sessions per chart bucket, by the bucket each session started in. */
    public Map<LocalDateTime, Traffic> usageSeries(AnalyticsQuery q) {
        Map<LocalDateTime, Traffic> out = new HashMap<>();
        jdbc.query("""
                WITH %s
                SELECT date_trunc(CAST(:unit AS text), %s) AS bucket,
                       COALESCE(SUM(up_bytes), 0) AS up_bytes, COALESCE(SUM(down_bytes), 0) AS down_bytes,
                       COUNT(*) AS sessions
                FROM sess GROUP BY 1
                """.formatted(sess(STARTED), local("started_at")), params(q),
                rs -> {
                    out.put(rs.getTimestamp("bucket").toLocalDateTime(),
                            new Traffic(rs.getLong("up_bytes"), rs.getLong("down_bytes"), rs.getLong("sessions")));
                });
        return out;
    }

    /** Sessions open at any time in each chart bucket (only the part of the bucket inside the range). */
    public Map<LocalDateTime, Long> activeSessionSeries(AnalyticsQuery q) {
        List<AnalyticsQuery.Bucket> buckets = q.buckets();
        Map<LocalDateTime, Long> out = new HashMap<>();
        if (buckets.isEmpty()) {
            return out;
        }
        jdbc.query("""
                WITH %s, b AS (
                    SELECT g AS local_start,
                           GREATEST(((g AT TIME ZONE :tz) AT TIME ZONE 'Africa/Nairobi'), :from) AS s,
                           LEAST((((g + CAST(:step AS interval)) AT TIME ZONE :tz) AT TIME ZONE 'Africa/Nairobi'), :to) AS e
                    FROM generate_series(CAST(:first AS timestamp), CAST(:last AS timestamp), CAST(:step AS interval)) g
                )
                SELECT b.local_start AS bucket, COUNT(sess.radacctid) AS sessions
                FROM b
                LEFT JOIN sess ON sess.started_at < b.e AND sess.ended_at >= b.s
                GROUP BY b.local_start
                """.formatted(sess(OVERLAPPING)), params(q)
                        .addValue("step", q.interval().step)
                        .addValue("first", buckets.get(0).start())
                        .addValue("last", buckets.get(buckets.size() - 1).start()),
                rs -> {
                    out.put(rs.getTimestamp("bucket").toLocalDateTime(), rs.getLong("sessions"));
                });
        return out;
    }

    /** The most sessions open at the same moment in the range. */
    public long peakConcurrentSessions(AnalyticsQuery q) {
        Long peak = jdbc.queryForObject("""
                WITH %s, ev AS (
                    SELECT GREATEST(started_at, :from) AS at, 1 AS delta FROM sess
                    UNION ALL
                    SELECT ended_at, -1 FROM sess WHERE NOT is_open OR ended_at < :now - MAKE_INTERVAL(mins => %d)
                )
                SELECT COALESCE(MAX(running), 0)
                FROM (SELECT SUM(delta) OVER (ORDER BY at, delta DESC) AS running FROM ev) x
                """.formatted(sess(OVERLAPPING), ONLINE_WITHIN_MINUTES), params(q), Long.class);
        return peak == null ? 0L : peak;
    }

    /** Sessions the router is reporting now (no Stop, heard from in the last 15 minutes). */
    public long onlineNow(AnalyticsQuery q) {
        Long online = jdbc.queryForObject("""
                WITH %s
                SELECT COUNT(*) FROM sess
                """.formatted(sess("ra.acctstoptime IS NULL AND COALESCE(ra.acctupdatetime, ra.acctstarttime) "
                        + "> :now - MAKE_INTERVAL(mins => " + ONLINE_WITHIN_MINUTES + ")")), params(q), Long.class);
        return online == null ? 0L : online;
    }

    /** Traffic by plan for sessions started in the range; key null = no plan could be matched. */
    public List<PlanUsage> usageByPlan(AnalyticsQuery q, int limit) {
        return jdbc.query("""
                WITH %s, %s
                SELECT CASE WHEN account_id IS NOT NULL THEN 'P:' || CAST(pppoe_package_id AS varchar)
                            ELSE 'H:' || COALESCE(CAST(hotspot_package_id AS varchar), hotspot_package_name) END AS plan_key,
                       MAX(COALESCE(pppoe_package_name, hotspot_package_name)) AS plan_name,
                       MAX(CASE WHEN account_id IS NOT NULL THEN 'PPPOE' ELSE 'HOTSPOT' END) AS service,
                       COALESCE(SUM(up_bytes + down_bytes), 0) AS bytes
                FROM who
                GROUP BY 1
                HAVING COALESCE(SUM(up_bytes + down_bytes), 0) > 0
                ORDER BY 4 DESC
                LIMIT :limit
                """.formatted(sess(STARTED), SESS_WHO), params(q).addValue("limit", limit),
                (rs, i) -> new PlanUsage(rs.getString("plan_key"), rs.getString("plan_name"),
                        rs.getString("service"), rs.getLong("bytes")));
    }

    /** Traffic for the named plans over the query's dates (the comparison column of usage by plan). */
    public Map<String, Long> usageForPlans(AnalyticsQuery q) {
        Map<String, Long> out = new HashMap<>();
        jdbc.query("""
                WITH %s, %s
                SELECT CASE WHEN account_id IS NOT NULL THEN 'P:' || CAST(pppoe_package_id AS varchar)
                            ELSE 'H:' || COALESCE(CAST(hotspot_package_id AS varchar), hotspot_package_name) END AS plan_key,
                       COALESCE(SUM(up_bytes + down_bytes), 0) AS bytes
                FROM who GROUP BY 1
                """.formatted(sess(STARTED), SESS_WHO), params(q),
                rs -> {
                    out.put(rs.getString("plan_key"), rs.getLong("bytes"));
                });
        return out;
    }

    /** Heaviest users of sessions started in the range. Hotspot users are named by a masked number or device. */
    public List<Talker> topTalkers(AnalyticsQuery q, int limit) {
        return jdbc.query("""
                WITH %s, %s
                SELECT CASE WHEN account_id IS NOT NULL THEN 'P:' || CAST(account_id AS varchar)
                            ELSE COALESCE(hotspot_ident, 'D:' || md5(UPPER(COALESCE(callingstationid, username)))) END AS user_key,
                       MAX(CASE WHEN account_id IS NOT NULL THEN account_name
                                WHEN hotspot_phone9 IS NOT NULL THEN %s
                                ELSE 'Device ' || LEFT(UPPER(COALESCE(callingstationid, username)), 8) || ':**:**:**' END) AS user_name,
                       MAX(CASE WHEN account_id IS NOT NULL THEN 'PPPOE' ELSE 'HOTSPOT' END) AS service,
                       MAX(device_name) AS router_name,
                       COALESCE(SUM(up_bytes + down_bytes), 0) AS bytes,
                       COUNT(*) AS sessions
                FROM who
                GROUP BY 1
                HAVING COALESCE(SUM(up_bytes + down_bytes), 0) > 0
                ORDER BY 5 DESC
                LIMIT :limit
                """.formatted(sess(STARTED), SESS_WHO, masked("hotspot_phone9")), params(q).addValue("limit", limit),
                (rs, i) -> new Talker(rs.getString("user_key"), rs.getString("user_name"), rs.getString("service"),
                        rs.getString("router_name"), rs.getLong("bytes"), rs.getLong("sessions")));
    }

    /**
     * Distinct users online by ISO weekday and hour of day (company time): a user counts in
     * every hour one of their sessions was open. Also the number of sessions measured.
     */
    public TrafficHeat trafficHeatmap(AnalyticsQuery q) {
        String sess = sess(OVERLAPPING);
        List<HeatCell> cells = jdbc.query("""
                WITH %s
                SELECT CAST(EXTRACT(ISODOW FROM h) AS int) AS dow, CAST(EXTRACT(HOUR FROM h) AS int) AS hr,
                       COUNT(DISTINCT sess.username) AS users
                FROM sess
                CROSS JOIN LATERAL generate_series(
                    date_trunc('hour', %s),
                    %s,
                    INTERVAL '1 hour') h
                GROUP BY 1, 2
                """.formatted(sess, local("GREATEST(sess.started_at, :from)"),
                        local("LEAST(sess.ended_at, :to - INTERVAL '1 second')")), params(q),
                (rs, i) -> new HeatCell(rs.getInt("dow"), rs.getInt("hr"), rs.getLong("users"), null));
        Long sessions = jdbc.queryForObject("WITH %s SELECT COUNT(*) FROM sess".formatted(sess), params(q), Long.class);
        return new TrafficHeat(cells, sessions == null ? 0L : sessions);
    }

    /**
     * Seconds each monitored router was down in the range, from its outage records (only
     * the part of an outage inside the range; an outage still open runs to now).
     */
    public List<Downtime> downtime(AnalyticsQuery q) {
        return jdbc.query("""
                SELECT nr.idxno, nr.name, MIN(nd.id) AS device_id,
                       COALESCE(SUM(EXTRACT(EPOCH FROM (LEAST(COALESCE(o.resolved_at, :now), :to)
                                                        - GREATEST(o.started_at, :from)))), 0) AS seconds,
                       COUNT(DISTINCT o.id) AS outages,
                       COALESCE(BOOL_OR(o.status = 'IN_PROGRESS'), FALSE) AS ongoing
                FROM network_routers nr
                LEFT JOIN network_device nd ON nd.router_id = nr.idxno
                LEFT JOIN network_outages o
                       ON o.router_idxno = nr.idxno
                      AND o.started_at < LEAST(:to, :now)
                      AND COALESCE(o.resolved_at, :now) > :from
                WHERE (%s OR nr.company_id = CAST(:scope AS varchar))
                  AND (%s OR nd.id = CAST(:router AS bigint))
                GROUP BY nr.idxno, nr.name
                ORDER BY 4 DESC, nr.name
                """.formatted(NO_SCOPE, NO_ROUTER), params(q),
                (rs, i) -> {
                    long device = rs.getLong("device_id");
                    Long deviceId = rs.wasNull() ? null : device;
                    return new Downtime(rs.getLong("idxno"), deviceId, rs.getString("name"),
                            Math.max(0L, Math.round(rs.getDouble("seconds"))), rs.getLong("outages"),
                            rs.getBoolean("ongoing"));
                });
    }

    /**
     * Every router in scope (also those with no activity in the range) with its
     * subscribers (PPPoE accounts on it, plus hotspot customers who used it in the range)
     * and the sessions and traffic of sessions started in the range.
     */
    public List<RouterRow> routers(AnalyticsQuery q) {
        return jdbc.query("""
                WITH %1$s, traffic AS (
                    SELECT device_id, COUNT(*) AS sessions, COALESCE(SUM(up_bytes + down_bytes), 0) AS bytes
                    FROM sess WHERE device_id IS NOT NULL GROUP BY device_id
                ), pppoe AS (
                    SELECT pa.network_device_id AS device_id, COUNT(*) AS subs
                    FROM pppoe_accounts pa WHERE pa.network_device_id IS NOT NULL GROUP BY 1
                ), hot AS (
                    SELECT hs.device_id, COUNT(DISTINCT %2$s) AS subs
                    FROM hotspot_session hs
                    WHERE %3$s AND hs.device_id IS NOT NULL
                      AND hs.created_at >= :from AND hs.created_at < :to
                    GROUP BY hs.device_id
                )
                SELECT nd.id, nd.name, nd.online, nd.last_seen_at,
                       COALESCE(pppoe.subs, 0) + COALESCE(hot.subs, 0) AS subscribers,
                       COALESCE(traffic.sessions, 0) AS sessions, COALESCE(traffic.bytes, 0) AS bytes
                FROM network_device nd
                LEFT JOIN traffic ON traffic.device_id = nd.id
                LEFT JOIN pppoe ON pppoe.device_id = nd.id
                LEFT JOIN hot ON hot.device_id = nd.id
                WHERE COALESCE(nd.active, TRUE)
                  AND (%4$s OR nd.company_id = CAST(:scope AS varchar))
                  AND (%5$s OR nd.id = CAST(:router AS bigint))
                ORDER BY nd.name
                """.formatted(sess(STARTED), HS_IDENT, HS_USED, NO_SCOPE, NO_ROUTER), params(q),
                (rs, i) -> {
                    boolean online = rs.getBoolean("online");
                    Boolean onlineOrNull = rs.wasNull() ? null : online;
                    java.sql.Timestamp seen = rs.getTimestamp("last_seen_at");
                    return new RouterRow(rs.getLong("id"), rs.getString("name"), onlineOrNull,
                            seen == null ? null : seen.toLocalDateTime(), rs.getLong("subscribers"),
                            rs.getLong("sessions"), rs.getLong("bytes"));
                });
    }

    public record RouterOption(long deviceId, String name, Boolean online) {
    }

    /** The routers a report can be narrowed to: every active router of the company. */
    public List<RouterOption> routerOptions(String scope) {
        return jdbc.query("""
                SELECT nd.id, nd.name, nd.online
                FROM network_device nd
                WHERE COALESCE(nd.active, TRUE)
                  AND (%s OR nd.company_id = CAST(:scope AS varchar))
                ORDER BY nd.name
                """.formatted(NO_SCOPE), new MapSqlParameterSource("scope", scope),
                (rs, i) -> {
                    boolean online = rs.getBoolean("online");
                    return new RouterOption(rs.getLong("id"), rs.getString("name"), rs.wasNull() ? null : online);
                });
    }

    static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
