package com.ikonex.ibs_api.finance.payment.service;

import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.finance.payment.dto.PaymentReceivedDTO;
import com.ikonex.ibs_api.finance.payment.dto.PaymentsReceivedResponse;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * M-Pesa receipts (ledger debits to 1110) traced back to the payer and the outcome.
 * <p>
 * A posting's source_id is the payment id: trigger_payments for MPESA_HOTSPOT /
 * MPESA_TV / MPESA_RECEIPT, pppoe_payments for MPESA_PPPOE. From the payment the
 * row reaches the payer phone, receipt, package, router and hotspot session.
 * <p>
 * "Connected" is evidence-based: the router accounted traffic (radacct) for this
 * purchase's voucher or device, starting after the payment and before the
 * session's validity ended. A later purchase by the same device does not count.
 */
@Service
@RequiredArgsConstructor
public class PaymentsReceivedService {

    public static final int MAX_PAGE_SIZE = 200;
    static final Set<String> CONNECTIONS = Set.of(
            "CONNECTED", "CONNECTING", "NOT_CONNECTED", "COMPENSATED", "NO_DEVICE", "NOT_APPLICABLE", "UNLINKED");

    private final JdbcTemplate jdbcTemplate;
    private final ScopedQueryService scopedQueryService;

    /** One row per 1110 debit; params: company, search, connection (all nullable). */
    public static final String PAYMENTS_CTE = """
            WITH params AS (
                SELECT CAST(? AS varchar) AS company,
                       NULLIF(LOWER(REGEXP_REPLACE(COALESCE(CAST(? AS varchar), ''), '\\s', '', 'g')), '') AS search,
                       CAST(? AS varchar) AS connection
            ),
            payments AS (
                SELECT
                    ap.id AS posting_id,
                    COALESCE(tp.id, pp.id) AS payment_id,
                    ap.occurred_at,
                    ap.amount,
                    ap.currency,
                    ap.company_id,
                    CASE WHEN ap.source_type = 'MPESA_PPPOE' OR pp.id IS NOT NULL THEN 'PPPOE'
                         WHEN ap.source_type = 'MPESA_TV' OR UPPER(COALESCE(tp.package_category, np.package_category, '')) = 'TV'
                              OR UPPER(COALESCE(np.service_type, '')) = 'TV' THEN 'TV'
                         WHEN tp.id IS NOT NULL THEN 'HOTSPOT'
                         ELSE COALESCE(NULLIF(ap.service_type, 'GENERIC'), 'OTHER') END AS service,
                    COALESCE(tp.customer_number, pp.phone_number) AS phone,
                    COALESCE(cp.full_name, cust.full_name) AS customer_name,
                    COALESCE(tp.mpesa_receipt, pp.mpesa_receipt) AS mpesa_receipt,
                    -- the name recorded when it was sold; the package itself may have been renamed
                    -- since, or (older sales) now belong to another company
                    COALESCE(tp.package_name, hs.package_name, np.package_name) AS package_name,
                    nd.name AS router_name,
                    hs.voucher_code,
                    hs.id AS session_id,
                    comp.voucher_code AS compensation_voucher,
                    CASE
                        WHEN tp.id IS NULL AND pp.id IS NULL THEN 'UNLINKED'
                        WHEN pp.id IS NOT NULL THEN 'NOT_APPLICABLE'
                        WHEN comp.id IS NOT NULL THEN 'COMPENSATED'
                        WHEN seen.connected THEN 'CONNECTED'
                        WHEN hs.id IS NULL THEN 'NO_DEVICE'
                        WHEN COALESCE(tp.updated_at, tp.datecreated) > LOCALTIMESTAMP - INTERVAL '5 minutes' THEN 'CONNECTING'
                        ELSE 'NOT_CONNECTED' END AS connection
                FROM account_postings ap
                CROSS JOIN params p
                LEFT JOIN trigger_payments tp ON tp.id = ap.source_id AND ap.source_type <> 'MPESA_PPPOE'
                LEFT JOIN pppoe_payments pp ON pp.id = ap.source_id AND ap.source_type = 'MPESA_PPPOE'
                LEFT JOIN net_packages np ON np.idxno = tp.package_id
                LEFT JOIN hotspot_session hs ON hs.id = tp.session_id
                LEFT JOIN network_device nd ON nd.id = COALESCE(tp.router_id, hs.device_id)
                LEFT JOIN customers cp ON cp.customer_id = pp.customer_id
                -- Same-company customer; customers store 07XXXXXXXX, M-Pesa 2547XXXXXXXX.
                LEFT JOIN LATERAL (
                    SELECT c0.full_name FROM customers c0
                    WHERE tp.customer_number IS NOT NULL
                      AND RIGHT(REGEXP_REPLACE(c0.phone_number, '[^0-9]', '', 'g'), 9)
                          = RIGHT(REGEXP_REPLACE(tp.customer_number, '[^0-9]', '', 'g'), 9)
                      AND c0.company_id IS NOT DISTINCT FROM ap.company_id
                    ORDER BY c0.full_name LIMIT 1
                ) cust ON TRUE
                LEFT JOIN LATERAL (
                    SELECT cv.id, cv.voucher_code FROM hotspot_session cv
                    WHERE cv.payment_id = tp.id AND cv.voucher_type = 'COMPENSATION'
                    LIMIT 1
                ) comp ON TRUE
                -- One probe per key, each through its own index; the start time is checked on the
                -- few rows found. Written as one OR, Postgres also intersected the start-time index:
                -- 12,000 radacct rows read per payment, 4.9 s for all companies on 22 Oct. The
                -- "+ INTERVAL '0'" keeps the start-time index out of these probes.
                LEFT JOIN LATERAL (
                    SELECT COALESCE(hs.expires_at, hs.ended_at,
                               tp.datecreated + MAKE_INTERVAL(secs => COALESCE(hs.session_timeout, 86400))) AS valid_to
                ) win ON TRUE
                LEFT JOIN LATERAL (
                    SELECT EXISTS (SELECT 1 FROM radacct r
                                   WHERE r.username = hs.voucher_code
                                     AND r.acctstarttime + INTERVAL '0' >= tp.datecreated
                                     AND r.acctstarttime + INTERVAL '0' <= win.valid_to)
                        OR EXISTS (SELECT 1 FROM radacct r
                                   WHERE r.username = UPPER(hs.mac_address)
                                     AND r.acctstarttime + INTERVAL '0' >= tp.datecreated
                                     AND r.acctstarttime + INTERVAL '0' <= win.valid_to)
                        OR EXISTS (SELECT 1 FROM radacct r
                                   WHERE UPPER(r.callingstationid) = UPPER(hs.mac_address)
                                     AND r.acctstarttime + INTERVAL '0' >= tp.datecreated
                                     AND r.acctstarttime + INTERVAL '0' <= win.valid_to) AS connected
                ) seen ON TRUE
                WHERE ap.account_code = '1110'
                  AND ap.amount > 0
                  AND (p.company IS NULL OR ap.company_id = p.company)
            ),
            filtered AS (
                SELECT pm.* FROM payments pm CROSS JOIN params p
                WHERE (p.connection IS NULL OR pm.connection = p.connection)
                  AND (p.search IS NULL OR LOWER(CONCAT_WS(' ',
                          pm.phone,
                          '0' || RIGHT(REGEXP_REPLACE(pm.phone, '[^0-9]', '', 'g'), 9),
                          pm.mpesa_receipt, pm.voucher_code, pm.compensation_voucher,
                          REPLACE(pm.customer_name, ' ', ''), REPLACE(pm.package_name, ' ', ''), pm.router_name))
                       LIKE '%' || p.search || '%')
            )
            """;

    /**
     * Rows, count and totals from one pass over the payments. The list used to be built three times
     * per page load (rows, count, totals): about 4.8 s each, 14.7 s per page on 22 Oct. The totals
     * ignore the search and connection filters, as before; the count follows them.
     */
    static final String PAGE_SQL = PAYMENTS_CTE.replaceFirst("payments AS \\(", "payments AS MATERIALIZED (") + """
            , kpi AS (
                SELECT
                    COALESCE(SUM(amount) FILTER (WHERE occurred_at >= DATE_TRUNC('day', LOCALTIMESTAMP)), 0) AS kpi_today,
                    COALESCE(SUM(amount) FILTER (WHERE occurred_at >= DATE_TRUNC('week', LOCALTIMESTAMP)), 0) AS kpi_week,
                    COALESCE(SUM(amount) FILTER (WHERE occurred_at >= DATE_TRUNC('month', LOCALTIMESTAMP)), 0) AS kpi_month,
                    COALESCE(SUM(amount), 0) AS kpi_total,
                    COUNT(*) AS kpi_count,
                    COUNT(*) FILTER (WHERE connection = 'NOT_CONNECTED') AS kpi_not_connected,
                    COUNT(*) FILTER (WHERE connection = 'COMPENSATED') AS kpi_compensated
                FROM payments
            ),
            matched AS (SELECT COUNT(*) AS total_rows FROM filtered),
            page AS (
                SELECT * FROM filtered
                ORDER BY occurred_at DESC, posting_id
                LIMIT ? OFFSET ?
            )
            SELECT kpi.*, matched.total_rows, page.*
            FROM kpi CROSS JOIN matched LEFT JOIN page ON TRUE
            ORDER BY page.occurred_at DESC, page.posting_id
            """;

    @Transactional(readOnly = true)
    public PaymentsReceivedResponse list(Pageable pageable, String companyId, String search, String connection) {
        String company = scopedQueryService.resolveRequestedCompanyScope(blankToNull(companyId));
        String conn = normalizeConnection(connection);
        String term = blankToNull(search);
        Pageable page = clamp(pageable);

        List<PaymentReceivedDTO> rows = new java.util.ArrayList<>();
        PaymentsReceivedResponse.Kpis[] kpis = new PaymentsReceivedResponse.Kpis[1];
        long[] total = new long[1];
        jdbcTemplate.query(PAGE_SQL, rs -> {
            if (kpis[0] == null) {
                kpis[0] = PaymentsReceivedResponse.Kpis.builder()
                        .today(rs.getBigDecimal("kpi_today"))
                        .thisWeek(rs.getBigDecimal("kpi_week"))
                        .thisMonth(rs.getBigDecimal("kpi_month"))
                        .total(rs.getBigDecimal("kpi_total"))
                        .paymentCount(rs.getLong("kpi_count"))
                        .notConnectedCount(rs.getLong("kpi_not_connected"))
                        .compensatedCount(rs.getLong("kpi_compensated"))
                        .currency("KES")
                        .build();
                total[0] = rs.getLong("total_rows");
            }
            // the summary row is always there; an empty page carries no payment columns
            if (rs.getObject("posting_id") != null) {
                rows.add(PaymentReceivedDTO.builder()
                        .postingId(rs.getObject("posting_id", UUID.class))
                        .paymentId(rs.getObject("payment_id", UUID.class))
                        .occurredAt(ApiTime.fromEat(rs.getTimestamp("occurred_at")))
                        .amount(rs.getBigDecimal("amount"))
                        .currency(rs.getString("currency") != null ? rs.getString("currency") : "KES")
                        .service(rs.getString("service"))
                        .phone(rs.getString("phone"))
                        .customerName(rs.getString("customer_name"))
                        .mpesaReceipt(rs.getString("mpesa_receipt"))
                        .packageName(rs.getString("package_name"))
                        .routerName(rs.getString("router_name"))
                        .voucherCode(rs.getString("voucher_code"))
                        .sessionId(rs.getObject("session_id") != null ? rs.getLong("session_id") : null)
                        .connection(rs.getString("connection"))
                        .compensationVoucher(rs.getString("compensation_voucher"))
                        .companyId(rs.getString("company_id"))
                        .build());
            }
        }, company, term, conn, page.getPageSize(), page.getOffset());

        return PaymentsReceivedResponse.builder()
                .kpis(kpis[0])
                .payments(new PageImpl<>(rows, page, total[0]))
                .companyId(company)
                .generatedAt(Instant.now())
                .build();
    }

    static String normalizeConnection(String connection) {
        if (connection == null || connection.isBlank()) {
            return null;
        }
        String c = connection.trim().toUpperCase();
        if (!CONNECTIONS.contains(c)) {
            throw new com.ikonex.ibs_api.common.exception.ApiException(
                    "connection must be one of " + CONNECTIONS, org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        return c;
    }

    static Pageable clamp(Pageable pageable) {
        if (pageable == null || pageable.isUnpaged()) {
            return PageRequest.of(0, 50);
        }
        return PageRequest.of(Math.max(0, pageable.getPageNumber()),
                Math.max(1, Math.min(pageable.getPageSize(), MAX_PAGE_SIZE)));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
