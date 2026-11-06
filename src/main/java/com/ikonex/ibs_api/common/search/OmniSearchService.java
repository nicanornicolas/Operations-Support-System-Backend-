package com.ikonex.ibs_api.common.search;

import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.ikonex.ibs_api.platform.tenancy.TenantTaskDecorator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Read-only, tenant-scoped omni-search. Every lookup is a bounded, parameterized
 * query against trigram/btree indexes; results are merged per-category so one
 * dense category can never starve the rest of the palette.
 *
 * Enforcement plane: {@link ScopedQueryService#resolveEffectiveCompanyScope(null)}
 * (TenantContext → JWT claim). The resolved scope string and principal identity
 * are captured on the caller thread BEFORE parallel dispatch — the parallel
 * tasks never read ThreadLocals.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OmniSearchService {

    private static final int CATEGORY_FETCH = 8;
    private static final int CATEGORY_CAP = 5;
    private static final int TOTAL_CAP = 20;

    private static final String[] CATEGORY_ORDER = {
            SearchResultItem.CATEGORY_SUBSCRIBER,
            SearchResultItem.CATEGORY_ROUTER,
            SearchResultItem.CATEGORY_CPE,
            SearchResultItem.CATEGORY_PAYMENT,
            SearchResultItem.CATEGORY_TICKET
    };

    private final JdbcTemplate jdbcTemplate;
    private final ScopedQueryService scopedQueryService;

    private final ExecutorService searchExecutor = Executors.newFixedThreadPool(5, new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "omni-search");
            t.setDaemon(true);
            return t;
        }
    });

    /** The searches run for the company of the request that started them. */
    private final Executor boundSearchExecutor =
            task -> searchExecutor.execute(TenantTaskDecorator.propagating().decorate(task));

    @PreDestroy
    public void shutdown() {
        searchExecutor.shutdownNow();
    }

    public OmniSearchResponse search(String query, int limit) {
        long started = System.nanoTime();
        SearchQueryNormalizer.NormalizedQuery normalized = SearchQueryNormalizer.normalize(query);
        int effectiveLimit = Math.max(1, Math.min(limit < 1 ? 20 : limit, TOTAL_CAP));

        String companyScope = scopedQueryService.resolveEffectiveCompanyScope(null);
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        String stationId = principal != null ? principal.getStationId() : null;
        String operator = SecurityUtils.getCurrentUsername();

        List<SearchResultItem> merged = List.of();
        try {
            List<String> categories = categoryNames(normalized.kind());
            Map<String, List<SearchResultItem>> byCategory = new LinkedHashMap<>();
            for (String category : categories) {
                byCategory.put(category, null);
            }

            List<CompletableFuture<Void>> futures = new ArrayList<>();
            if (byCategory.containsKey(SearchResultItem.CATEGORY_SUBSCRIBER)) {
                futures.add(CompletableFuture.runAsync(() -> byCategory.put(
                        SearchResultItem.CATEGORY_SUBSCRIBER,
                        querySubscribers(companyScope, stationId, normalized)), boundSearchExecutor));
            }
            if (byCategory.containsKey(SearchResultItem.CATEGORY_ROUTER)) {
                futures.add(CompletableFuture.runAsync(() -> byCategory.put(
                        SearchResultItem.CATEGORY_ROUTER,
                        queryRouters(companyScope, stationId, normalized)), boundSearchExecutor));
            }
            if (byCategory.containsKey(SearchResultItem.CATEGORY_CPE)) {
                futures.add(CompletableFuture.runAsync(() -> byCategory.put(
                        SearchResultItem.CATEGORY_CPE,
                        queryCpes(companyScope, stationId, normalized)), boundSearchExecutor));
            }
            if (byCategory.containsKey(SearchResultItem.CATEGORY_PAYMENT)) {
                futures.add(CompletableFuture.runAsync(() -> byCategory.put(
                        SearchResultItem.CATEGORY_PAYMENT,
                        queryPayments(companyScope, normalized)), boundSearchExecutor));
            }
            if (byCategory.containsKey(SearchResultItem.CATEGORY_TICKET)) {
                futures.add(CompletableFuture.runAsync(() -> byCategory.put(
                        SearchResultItem.CATEGORY_TICKET,
                        queryTickets(companyScope, stationId, normalized)), boundSearchExecutor));
            }
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

            merged = interleave(byCategory, effectiveLimit);
        } catch (Exception e) {
            log.warn("[OMNI-SEARCH] operator={} query='{}' failed: {}", operator, query, e.getMessage());
        }

        long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
        return new OmniSearchResponse(query, elapsedMs, merged);
    }

    // ----------------------------------------------------------------

    private List<SearchResultItem> querySubscribers(String companyScope, String stationId,
                                                    SearchQueryNormalizer.NormalizedQuery q) {
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE deleted_at IS NULL");
        if (companyScope != null && !companyScope.isBlank()) {
            where.append(" AND company_id = ?");
            args.add(companyScope);
        }
        if (stationId != null && !stationId.isBlank()) {
            where.append(" AND station_id = ?");
            args.add(stationId);
        }

        String nameExpr = "(fname || ' ' || COALESCE(middle_name, '') || ' ' || COALESCE(other_name, ''))";
        if (q.kind() == SearchQueryNormalizer.Kind.PHONE) {
            where.append(andOr("phone_number", q.patterns(), args));
        } else {
            where.append(" AND (").append(nameExpr).append(" ILIKE ? OR email ILIKE ? OR username ILIKE ?)");
            args.add(contains(q.raw()));
            args.add(contains(q.raw()));
            args.add(contains(q.raw()));
        }

        StringBuilder orderBy = new StringBuilder(" ORDER BY ");
        String first = q.patterns().get(0);
        if (q.kind() == SearchQueryNormalizer.Kind.PHONE) {
            orderBy.append("CASE WHEN phone_number ILIKE ? THEN 0 ELSE 1 END");
            args.add(prefix(first));
        } else {
            orderBy.append("CASE WHEN ").append(nameExpr).append(" ILIKE ? OR email ILIKE ? THEN 0 ELSE 1 END");
            args.add(prefix(q.raw()));
            args.add(prefix(q.raw()));
        }
        orderBy.append(", idxno DESC LIMIT ").append(CATEGORY_FETCH);

        List<SearchResultItem> items = jdbcTemplate.query(
                "SELECT idxno, fname, middle_name, other_name, username, phone_number, company_id, isactive"
                        + " FROM users" + where + orderBy,
                (rs, row) -> {
                    String names = joinName(rs.getString("fname"), rs.getString("middle_name"), rs.getString("other_name"));
                    boolean active = rs.getBoolean("isactive");
                    return new SearchResultItem(
                            "CUST-" + rs.getLong("idxno"),
                            label(names, rs.getString("phone_number")),
                            "Login: " + rs.getString("username") + " · " + company(rs.getString("company_id")),
                            SearchResultItem.CATEGORY_SUBSCRIBER,
                            active ? "ACTIVE" : "INACTIVE",
                            active ? "emerald" : "zinc",
                            "/customers/" + rs.getLong("idxno"),
                            Map.of("idxno", String.valueOf(rs.getLong("idxno"))));
                },
                args.toArray());
        if (q.kind() == SearchQueryNormalizer.Kind.TEXT && !items.isEmpty()) {
            enrichPlans(items);
        }
        return items;
    }

    private void enrichPlans(List<SearchResultItem> subscribers) {
        List<Long> idxnos = new ArrayList<>();
        for (SearchResultItem item : subscribers) {
            String rawIdx = item.metadata().get("idxno");
            if (rawIdx != null) {
                try {
                    idxnos.add(Long.valueOf(rawIdx));
                } catch (NumberFormatException ignored) {
                    // skip rows without an owner id — plans are optional enrichment
                }
            }
        }
        if (idxnos.isEmpty()) {
            return;
        }
        Map<Long, String> planByCustomer = new HashMap<>();
        try {
            jdbcTemplate.query(
                    "SELECT s.customer_idxno, p.name FROM pppoe_subscriptions s"
                            + " JOIN pppoe_packages p ON p.id = s.package_id"
                            + " WHERE s.customer_idxno IN (" + placeholders(idxnos.size()) + ")"
                            + " AND s.status = 'ACTIVE'",
                    (ResultSetExtractor<Void>) rs -> {
                        while (rs.next()) {
                            planByCustomer.put(rs.getLong(1), rs.getString(2));
                        }
                        return null;
                    },
                    idxnos.toArray());
        } catch (Exception e) {
            log.warn("[OMNI-SEARCH] plan enrichment failed: {}", e.getMessage());
        }
        if (!planByCustomer.isEmpty()) {
            for (int i = 0; i < subscribers.size(); i++) {
                SearchResultItem item = subscribers.get(i);
                String plan = planByCustomer.get(Long.valueOf(item.metadata().get("idxno")));
                if (plan != null) {
                    subscribers.set(i, withSubtitle(item, "Plan: " + plan));
                }
            }
        }
    }

    private List<SearchResultItem> queryRouters(String companyScope, String stationId,
                                                SearchQueryNormalizer.NormalizedQuery q) {
        List<SearchResultItem> items = new ArrayList<>();
        String first = q.patterns().get(0);

        List<Object> deviceArgs = new ArrayList<>();
        StringBuilder deviceWhere = new StringBuilder(" WHERE 1=1");
        if (companyScope != null && !companyScope.isBlank()) {
            deviceWhere.append(" AND company_id = ?");
            deviceArgs.add(companyScope);
        }
        if (stationId != null && !stationId.isBlank()) {
            deviceWhere.append(" AND station_id = ?");
            deviceArgs.add(stationId);
        }
        deviceWhere.append(andOr("name", q.patterns(), deviceArgs));
        deviceWhere.append(" AND (ip_address ILIKE ? OR vpn_ip ILIKE ?)");
        deviceArgs.add(contains(first));
        deviceArgs.add(contains(first));
        deviceWhere.append(" ORDER BY CASE WHEN name ILIKE ? THEN 0 ELSE 1 END LIMIT ").append(CATEGORY_FETCH);
        deviceArgs.add(prefix(first));

        try {
            items.addAll(jdbcTemplate.query(
                    "SELECT id, name, ip_address, vpn_ip, online, site FROM network_device" + deviceWhere,
                    (rs, row) -> {
                        boolean online = rs.getBoolean("online");
                        return new SearchResultItem(
                                "RTR-" + rs.getLong("id"),
                                rs.getString("name"),
                                subtitle(rs.getString("site"), hostOr(rs.getString("vpn_ip"), rs.getString("ip_address"))),
                                SearchResultItem.CATEGORY_ROUTER,
                                online ? "ONLINE" : "OFFLINE",
                                online ? "emerald" : "rose",
                                "/network/routers?highlight=" + rs.getLong("id"),
                                Map.of());
                    },
                    deviceArgs.toArray()));
        } catch (Exception e) {
            log.warn("[OMNI-SEARCH] device router query failed: {}", e.getMessage());
        }

        List<Object> routerArgs = new ArrayList<>();
        StringBuilder routerWhere = new StringBuilder(" WHERE 1=1");
        if (companyScope != null && !companyScope.isBlank()) {
            routerWhere.append(" AND company_id = ?");
            routerArgs.add(companyScope);
        }
        routerWhere.append(andOr("name", q.patterns(), routerArgs));
        routerWhere.append(" AND (ip_address ILIKE ? OR vpn_ip ILIKE ?)");
        routerArgs.add(contains(first));
        routerArgs.add(contains(first));
        routerWhere.append(" ORDER BY CASE WHEN name ILIKE ? THEN 0 ELSE 1 END LIMIT ").append(CATEGORY_FETCH);
        routerArgs.add(prefix(first));

        try {
            items.addAll(jdbcTemplate.query(
                    "SELECT idxno, name, ip_address, vpn_ip, node_status FROM network_routers" + routerWhere,
                    (rs, row) -> {
                        String status = rs.getString("node_status");
                        boolean online = status != null && status.toUpperCase().contains("ONLINE");
                        return new SearchResultItem(
                                "RTR-" + rs.getLong("idxno"),
                                rs.getString("name"),
                                subtitle("Discovered", hostOr(rs.getString("vpn_ip"), rs.getString("ip_address"))),
                                SearchResultItem.CATEGORY_ROUTER,
                                online ? "ONLINE" : status == null ? "UNKNOWN" : status,
                                online ? "emerald" : "rose",
                                "/network/mikrotik?highlight=" + rs.getLong("idxno"),
                                Map.of());
                    },
                    routerArgs.toArray()));
        } catch (Exception e) {
            log.warn("[OMNI-SEARCH] router row query failed: {}", e.getMessage());
        }
        return items;
    }

    private List<SearchResultItem> queryCpes(String companyScope, String stationId,
                                             SearchQueryNormalizer.NormalizedQuery q) {
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (companyScope != null && !companyScope.isBlank()) {
            where.append(" AND u.company_id = ?");
            args.add(companyScope);
        }
        if (stationId != null && !stationId.isBlank()) {
            where.append(" AND u.station_id = ?");
            args.add(stationId);
        }
        where.append(andOr("d.device_name", q.patterns(), args));
        where.append(andOr("d.mac_address", q.patterns(), args));
        where.append(" ORDER BY CASE WHEN d.mac_address ILIKE ? OR d.device_name ILIKE ? THEN 0 ELSE 1 END")
                .append(" LIMIT ").append(CATEGORY_FETCH);
        String firstPrefix = prefix(q.patterns().get(0));
        args.add(firstPrefix);
        args.add(firstPrefix);

        return jdbcTemplate.query(
                "SELECT d.idxno, d.device_name, d.mac_address, d.status, u.idxno AS owner_idxno"
                        + " FROM customer_devices d JOIN users u ON u.idxno = d.customer_idxno" + where,
                (rs, row) -> {
                    String status = rs.getString("status");
                    return new SearchResultItem(
                            "CPE-" + rs.getLong("idxno"),
                            label(rs.getString("device_name"), rs.getString("mac_address")),
                            "Owner #" + rs.getLong("owner_idxno"),
                            SearchResultItem.CATEGORY_CPE,
                            status == null ? "UNKNOWN" : status,
                            colorForStatus(status),
                            "/customers/" + rs.getLong("owner_idxno"),
                            Map.of("ownerIdxno", String.valueOf(rs.getLong("owner_idxno"))));
                },
                args.toArray());
    }

    private List<SearchResultItem> queryPayments(String companyScope,
                                                 SearchQueryNormalizer.NormalizedQuery q) {
        List<SearchResultItem> items = new ArrayList<>();
        String first = q.patterns().get(0);

        List<Object> triggerArgs = new ArrayList<>();
        StringBuilder triggerWhere = new StringBuilder(" WHERE 1=1");
        if (companyScope != null && !companyScope.isBlank()) {
            triggerWhere.append(" AND t.company_id = ?");
            triggerArgs.add(companyScope);
        }
        // any of the columns may hold the query (they were AND-ed, so a receipt or phone
        // search had to appear in all three and found nothing)
        triggerWhere.append(anyOf(List.of("t.mpesa_receipt", "t.checkout_request_id", "t.customer_number"),
                q.patterns(), triggerArgs));
        triggerWhere.append(" ORDER BY CASE WHEN t.mpesa_receipt ILIKE ? THEN 0 ELSE 1 END, t.datecreated DESC")
                .append(" LIMIT ").append(CATEGORY_FETCH);
        triggerArgs.add(prefix(first));

        try {
            items.addAll(jdbcTemplate.query(
                    "SELECT t.id, t.mpesa_receipt, t.checkout_request_id, t.customer_number, t.amount, t.status"
                            + " FROM trigger_payments t" + triggerWhere,
                    (rs, row) -> paymentItem(
                            rs.getString("mpesa_receipt"),
                            rs.getString("checkout_request_id"),
                            rs.getBigDecimal("amount"),
                            rs.getString("customer_number"),
                            rs.getString("status"),
                            rs.getString("id")),
                    triggerArgs.toArray()));
        } catch (Exception e) {
            log.warn("[OMNI-SEARCH] trigger payment query failed: {}", e.getMessage());
        }


        List<Object> pppoeArgs = new ArrayList<>();
        StringBuilder pppoeWhere = new StringBuilder(" WHERE 1=1");
        if (companyScope != null && !companyScope.isBlank()) {
            pppoeWhere.append(" AND a.company_id = ?");
            pppoeArgs.add(companyScope);
        }
        pppoeWhere.append(anyOf(List.of("p.mpesa_receipt", "p.checkout_request_id", "p.phone_number"),
                q.patterns(), pppoeArgs));
        pppoeWhere.append(" ORDER BY CASE WHEN p.mpesa_receipt ILIKE ? THEN 0 ELSE 1 END, p.created_at DESC")
                .append(" LIMIT ").append(CATEGORY_FETCH);
        pppoeArgs.add(prefix(first));

        try {
            items.addAll(jdbcTemplate.query(
                    "SELECT p.mpesa_receipt, p.checkout_request_id, p.amount, p.status"
                            + " FROM pppoe_payments p JOIN pppoe_accounts a ON a.id = p.account_id" + pppoeWhere,
                    (rs, row) -> paymentItem(
                            rs.getString("mpesa_receipt"),
                            rs.getString("checkout_request_id"),
                            rs.getBigDecimal("amount"),
                            null,
                            rs.getString("status"),
                            null),
                    pppoeArgs.toArray()));
        } catch (Exception e) {
            log.warn("[OMNI-SEARCH] pppoe payment query failed: {}", e.getMessage());
        }

        items.addAll(queryPaybillLines(companyScope, q));
        return items;
    }

    /**
     * Paybill register lines (C2B / Daraja Pull): by receipt, by the account number the payer
     * typed, or by phone, including the forms M-Pesa hides it in (SHA-256 hash, masked).
     * Row security limits them to the caller's company; system administrators also see lines
     * of a shared paybill that match no account.
     */
    private List<SearchResultItem> queryPaybillLines(String companyScope, SearchQueryNormalizer.NormalizedQuery q) {
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (companyScope != null && !companyScope.isBlank()) {
            where.append(" AND t.tenant_id = (SELECT c.id FROM companies c WHERE upper(c.code) = upper(?))");
            args.add(companyScope);
        }
        com.ikonex.ibs_api.paymentintegration.service.PaybillTransactionRegister.appendSearch(where, args, q.raw());
        where.append(" ORDER BY COALESCE(t.paid_at, t.created_at) DESC LIMIT ").append(CATEGORY_FETCH);
        try {
            return jdbcTemplate.query(
                    "SELECT t.receipt_no, t.amount, t.account_number, t.bill_ref, t.phone, t.msisdn, t.outcome, t.paid_at"
                            + " FROM paybill_transactions t" + where,
                    (rs, row) -> {
                        String receipt = rs.getString("receipt_no");
                        String account = rs.getString("account_number") != null ? rs.getString("account_number")
                                : rs.getString("bill_ref");
                        String payer = com.ikonex.ibs_api.paymentintegration.service.PaybillTransactionRegister
                                .payerOf(rs.getString("phone"), rs.getString("msisdn"));
                        BigDecimal amount = rs.getBigDecimal("amount");
                        String outcome = rs.getString("outcome");
                        return new SearchResultItem(
                                "PAYBILL-" + receipt,
                                "Paybill " + receipt + (account != null && !account.isBlank() ? " · Acc " + account : ""),
                                subtitle(amount != null ? "KSh " + amount.toPlainString() : null,
                                        payer != null ? "From " + payer : null),
                                SearchResultItem.CATEGORY_PAYMENT,
                                outcome,
                                "NEEDS_REVIEW".equals(outcome) || "NEW".equals(outcome) ? "amber"
                                        : ("RENEWED".equals(outcome) || "RECORDED".equals(outcome) || "HANDLED".equals(outcome) ? "emerald" : "zinc"),
                                "/finance/reconciliation?paybill=" + receipt,
                                Map.of("receipt", receipt));
                    },
                    args.toArray());
        } catch (Exception e) {
            log.warn("[OMNI-SEARCH] paybill register query failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<SearchResultItem> queryTickets(String companyScope, String stationId,
                                                SearchQueryNormalizer.NormalizedQuery q) {
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (companyScope != null && !companyScope.isBlank()) {
            where.append(" AND company_id = ?");
            args.add(companyScope);
        }
        if (stationId != null && !stationId.isBlank()) {
            where.append(" AND station_id = ?");
            args.add(stationId);
        }
        where.append(andOr("ticket_number", q.patterns(), args));
        where.append(andOr("title", q.patterns(), args));
        where.append(" ORDER BY CASE WHEN ticket_number ILIKE ? THEN 0 ELSE 1 END, created_at DESC")
                .append(" LIMIT ").append(CATEGORY_FETCH);
        args.add(prefix(q.raw()));

        return jdbcTemplate.query(
                "SELECT idxno, ticket_number, title, status, priority FROM tickets" + where,
                (rs, row) -> {
                    String status = rs.getString("status");
                    return new SearchResultItem(
                            "TKT-" + rs.getString("ticket_number"),
                            rs.getString("ticket_number") + " · " + rs.getString("title"),
                            "Priority: " + rs.getString("priority"),
                            SearchResultItem.CATEGORY_TICKET,
                            status,
                            colorForStatus(status),
                            "/customers/tickets?highlight=" + rs.getString("ticket_number"),
                            Map.of());
                },
                args.toArray());
    }

    private SearchResultItem paymentItem(String receipt, String checkoutId, BigDecimal amount,
                                         String customerNumber, String status, String id) {
        String ref = receipt != null && !receipt.isBlank() ? receipt
                : (checkoutId != null && !checkoutId.isBlank() ? checkoutId : id);
        String payload = ref == null ? "" : ref.toUpperCase();
        return new SearchResultItem(
                "PAY-" + (ref == null ? id : ref),
                "Receipt " + payload,
                subtitle(amount != null ? "KSh " + amount.toPlainString() : null,
                        customerNumber != null && !customerNumber.isBlank() ? "From " + customerNumber : "PPPoE"),
                SearchResultItem.CATEGORY_PAYMENT,
                status == null ? "UNKNOWN" : status,
                colorForStatus(status),
                "/finance/billing/payments?highlight=" + payload,
                Map.of());
    }

    // ----------------------------------------------------------------

    private List<String> categoryNames(SearchQueryNormalizer.Kind kind) {
        List<String> cats = new ArrayList<>();
        switch (kind) {
            case PHONE:
                cats.add(SearchResultItem.CATEGORY_SUBSCRIBER);
                cats.add(SearchResultItem.CATEGORY_PAYMENT);
                break;
            case MAC:
                cats.add(SearchResultItem.CATEGORY_CPE);
                break;
            case RECEIPT:
                cats.add(SearchResultItem.CATEGORY_PAYMENT);
                break;
            default:
                cats.addAll(Arrays.asList(CATEGORY_ORDER ));
        }
        return cats;
    }

    private List<SearchResultItem> interleave(Map<String, List<SearchResultItem>> byCategory, int limit) {
        Map<String, List<SearchResultItem>> capped = new LinkedHashMap<>();
        int[] idx = new int[CATEGORY_ORDER.length];
        for (int i = 0; i < CATEGORY_ORDER.length; i++) {
            List<SearchResultItem> rows = byCategory.get(CATEGORY_ORDER[i]);
            capped.put(CATEGORY_ORDER[i], rows == null ? List.of() : rows.subList(0, Math.min(rows.size(), CATEGORY_CAP)));
        }
        List<SearchResultItem> out = new ArrayList<>();
        int total = 0;
        boolean progress;
        do {
            progress = false;
            for (int i = 0; i < CATEGORY_ORDER.length && total < limit; i++) {
                List<SearchResultItem> rows = capped.get(CATEGORY_ORDER[i]);
                if (idx[i] < rows.size()) {
                    out.add(rows.get(idx[i]++));
                    total++;
                    progress = true;
                }
            }
        } while (progress && total < limit);
        return out;
    }

    // ----------------------------------------------------------------

    private static String andOr(String column, List<String> patterns, List<Object> args) {
        StringBuilder sb = new StringBuilder(" AND (");
        for (int i = 0; i < patterns.size(); i++) {
            if (i > 0) {
                sb.append(" OR ");
            }
            sb.append(column).append(" ILIKE ?");
            args.add(contains(patterns.get(i)));
        }
        return sb.append(')').toString();
    }

    /** {@code AND (c1 ILIKE p1 OR c1 ILIKE p2 OR c2 ILIKE p1 ...)}: the query in any of the columns. */
    private static String anyOf(List<String> columns, List<String> patterns, List<Object> args) {
        StringBuilder sb = new StringBuilder(" AND (");
        boolean first = true;
        for (String column : columns) {
            for (String pattern : patterns) {
                if (!first) {
                    sb.append(" OR ");
                }
                first = false;
                sb.append(column).append(" ILIKE ?");
                args.add(contains(pattern));
            }
        }
        return sb.append(')').toString();
    }

    private static String placeholders(int n) {
        return String.join(",", Collections.nCopies(n, "?"));
    }

    private static String contains(String value) {
        return "%" + escapeLike(value) + "%";
    }

    private static String prefix(String value) {
        return escapeLike(value) + "%";
    }

    private static String escapeLike(String value) {
        String s = value == null ? "" : value;
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String company(String code) {
        return code == null ? "No company" : code;
    }

    private static String label(String first, String second) {
        if (first == null || first.isBlank()) {
            return second;
        }
        if (second == null || second.isBlank()) {
            return first;
        }
        return first + " (" + second + ")";
    }

    private static String joinName(String f, String m, String o) {
        StringBuilder sb = new StringBuilder();
        appendIf(sb, f);
        appendIf(sb, m);
        appendIf(sb, o);
        return sb.length() == 0 ? "Unknown" : sb.toString().trim();
    }

    private static void appendIf(StringBuilder sb, String value) {
        if (value != null && !value.isBlank()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(value);
        }
    }

    private static SearchResultItem withSubtitle(SearchResultItem item, String subtitle) {
        return new SearchResultItem(item.id(), item.title(), subtitle, item.category(),
                item.statusPill(), item.statusColor(), item.navigationUrl(), item.metadata());
    }

    private static String subtitle(String a, String b) {
        if (a == null || a.isBlank()) {
            return b == null ? "" : b;
        }
        if (b == null || b.isBlank()) {
            return a;
        }
        return a + " · " + b;
    }

    private static String hostOr(String vpn, String ip) {
        return vpn != null && !vpn.isBlank() ? vpn : (ip == null ? "" : ip);
    }

    private static String colorForStatus(String status) {
        if (status == null) {
            return "zinc";
        }
        String s = status.toUpperCase();
        if (s.contains("COMPLETED") || s.contains("ONLINE") || s.contains("ACTIVE") || s.contains("RESOLVED")) {
            return "emerald";
        }
        if (s.contains("PENDING") || s.contains("IN_PROGRESS") || s.contains("IN-PROGRESS") || s.contains("OPEN")) {
            return "amber";
        }
        if (s.contains("FAILED") || s.contains("ERROR")) {
            return "rose";
        }
        return "zinc";
    }
}
