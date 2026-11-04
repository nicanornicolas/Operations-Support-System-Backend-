package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository;
import com.ikonex.ibs_api.domain.investor.repository.RevenueShareRuleRepository;
import com.ikonex.ibs_api.domain.investor.scheduler.InvestorBillingScheduler;
import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * A month-end statement as a PDF (owner request, 2026-11-04): the investor's invoice for the
 * month. It shows the revenue credited under the agreement, router by router, the system fee
 * worked out from it, the total due, the due and suspension days, and how to pay.
 *
 * <p>Read in platform scope: the caller decides who may have which statement (the investor
 * their own, a company admin their company's, a SYSADMIN any), and this checks it.</p>
 */
@Service
@RequiredArgsConstructor
public class InvestorStatementPdfService {

    private static final ZoneId EAT = ZoneId.of("Africa/Nairobi");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);
    private static final String REVENUE = "((ap.account_code LIKE '4%' AND ap.account_code <> '4700') "
            + "OR ap.account_code IN ('HOTSPOT_REVENUE', 'PPPOE_REVENUE'))";

    private final JdbcTemplate jdbc;
    private final CompanyWork companyWork;
    private final InvestorAgreementRepository agreementRepository;
    private final RevenueShareRuleRepository ruleRepository;
    private final InvestorBillingScheduler billing;

    public record Pdf(String fileName, byte[] bytes) {
    }

    /** Who is asking: an investor (their own only) or a company (its own only); both null = SYSADMIN. */
    public record Viewer(UUID investorId, UUID companyId) {
        public static Viewer platform() {
            return new Viewer(null, null);
        }
    }

    record Header(UUID id, String number, UUID companyId, UUID investorId, UUID agreementId, String period,
                  BigDecimal hotspotGross, int pppoePayers, BigDecimal hotspotFee, BigDecimal pppoeFee,
                  BigDecimal total, String status, LocalDateTime issued) {
    }

    record RouterLine(String name, BigDecimal hotspotAndTv, BigDecimal pppoe, int payers) {
    }

    public Pdf pdf(UUID statementId, Viewer viewer) {
        return companyWork.callUnder(null, "investor:statement-pdf", () -> {
            Header h = jdbc.query("""
                    SELECT id, snapshot_number, company_id, investor_id, agreement_id, period_year_month,
                           hotspot_gross_revenue, active_pppoe_subscribers, hotspot_maintenance_fee,
                           pppoe_maintenance_fee, total_maintenance_due, status, COALESCE(finalized_at, created_at)
                      FROM investor_billing_snapshots WHERE id = ?
                    """, rs -> rs.next() ? new Header(rs.getObject(1, UUID.class), rs.getString(2),
                    rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getString(6),
                    rs.getBigDecimal(7), rs.getInt(8), rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getBigDecimal(11),
                    rs.getString(12), rs.getTimestamp(13).toLocalDateTime()) : null, statementId);
            // another investor's or another company's statement is "not found", like any record
            if (h == null || (viewer.investorId() != null && !viewer.investorId().equals(h.investorId()))
                    || (viewer.companyId() != null && !viewer.companyId().equals(h.companyId()))) {
                throw new ApiException("Statement not found", HttpStatus.NOT_FOUND);
            }
            return new Pdf("statement-" + h.number() + ".pdf", render(h));
        });
    }

    private byte[] render(Header h) {
        InvestorAgreement agreement = agreementRepository.findById(h.agreementId())
                .orElseThrow(() -> new ApiException("Statement not found", HttpStatus.NOT_FOUND));
        YearMonth period = YearMonth.parse(h.period());
        String[] investor = jdbc.query("SELECT legal_name, code, contact_name, email, phone FROM investors WHERE id = ?",
                rs -> rs.next() ? new String[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)} : new String[5], h.investorId());
        String[] company = jdbc.query("SELECT name, code FROM companies WHERE id = ?",
                rs -> rs.next() ? new String[]{rs.getString(1), rs.getString(2)} : new String[2], h.companyId());
        LocalDate[] dates = jdbc.query("""
                SELECT due_date, suspend_date FROM platform_fee_entries WHERE snapshot_id = ? AND entry_type = 'CHARGE'
                """, rs -> rs.next() ? new LocalDate[]{rs.getObject(1, LocalDate.class), rs.getObject(2, LocalDate.class)}
                : null, h.id());
        List<RouterLine> routers = routers(agreement, period);
        List<String> rules = ruleRepository.findByAgreementIdAndIsActiveTrue(agreement.getId()).stream()
                .map(r -> switch (r.getCalculationBasis()) {
                    case PERCENTAGE_OF_GROSS -> (r.getServiceType().name().equals("PPPOE") ? "PPPoE" : "Hotspot and TV")
                            + ": " + plain(r.getRateValue()) + "% of revenue";
                    case FIXED_PER_ACTIVE_SUBSCRIBER -> (r.getServiceType().name().equals("PPPOE") ? "PPPoE" : "Hotspot and TV")
                            + ": KSh " + plain(r.getRateValue()) + " per paying customer";
                    case FIXED_MONTHLY -> (r.getServiceType().name().equals("PPPOE") ? "PPPoE" : "Hotspot and TV")
                            + ": KSh " + plain(r.getRateValue()) + " per month";
                }).toList();

        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            try (Pen pen = new Pen(document, page)) {
                pen.text(50, 790, PDType1Font.HELVETICA_BOLD, 18, "Month-end statement");
                pen.text(50, 770, PDType1Font.HELVETICA, 10, "Beesmart Billing - system fee for " + period.format(MONTH));
                pen.right(545, 790, PDType1Font.HELVETICA_BOLD, 11, h.number());
                pen.right(545, 775, PDType1Font.HELVETICA, 9, "Issued " + h.issued().toLocalDate().format(DAY));
                pen.right(545, 762, PDType1Font.HELVETICA, 9, "Status " + h.status());
                pen.rule(750);

                float y = 730;
                pen.text(50, y, PDType1Font.HELVETICA_BOLD, 9, "BILLED TO");
                pen.text(300, y, PDType1Font.HELVETICA_BOLD, 9, "AGREEMENT");
                y -= 15;
                pen.text(50, y, PDType1Font.HELVETICA_BOLD, 11, nz(investor[0]) + " (" + nz(investor[1]) + ")");
                pen.text(300, y, PDType1Font.HELVETICA_BOLD, 11, agreement.getName() + " (" + agreement.getAgreementCode() + ")");
                y -= 14;
                pen.text(50, y, PDType1Font.HELVETICA, 9, join(investor[2], investor[4]));
                pen.text(300, y, PDType1Font.HELVETICA, 9, "With " + nz(company[0]) + " (" + nz(company[1]) + ")");
                y -= 12;
                pen.text(50, y, PDType1Font.HELVETICA, 9, nz(investor[3]));
                for (String rule : rules) {
                    pen.text(300, y, PDType1Font.HELVETICA, 9, rule);
                    y -= 12;
                }

                y -= 18;
                pen.text(50, y, PDType1Font.HELVETICA_BOLD, 11, "Revenue credited to you in " + period.format(MONTH));
                y -= 18;
                pen.text(50, y, PDType1Font.HELVETICA_BOLD, 9, "Router");
                pen.right(370, y, PDType1Font.HELVETICA_BOLD, 9, "Hotspot and TV");
                pen.right(460, y, PDType1Font.HELVETICA_BOLD, 9, "PPPoE");
                pen.right(545, y, PDType1Font.HELVETICA_BOLD, 9, "PPPoE paying");
                pen.rule(y - 5);
                y -= 18;
                BigDecimal hotspot = BigDecimal.ZERO, pppoe = BigDecimal.ZERO;
                if (routers.isEmpty()) {
                    pen.text(50, y, PDType1Font.HELVETICA, 9, "No revenue was credited under this agreement in the month.");
                    y -= 14;
                }
                for (RouterLine r : routers) {
                    if (y < 230) {
                        pen.text(50, y, PDType1Font.HELVETICA, 9, "... and " + (routers.size() - routers.indexOf(r)) + " more routers");
                        y -= 14;
                        break;
                    }
                    pen.text(50, y, PDType1Font.HELVETICA, 9, r.name());
                    pen.right(370, y, PDType1Font.HELVETICA, 9, kes(r.hotspotAndTv()));
                    pen.right(460, y, PDType1Font.HELVETICA, 9, kes(r.pppoe()));
                    pen.right(545, y, PDType1Font.HELVETICA, 9, String.valueOf(r.payers()));
                    hotspot = hotspot.add(r.hotspotAndTv());
                    pppoe = pppoe.add(r.pppoe());
                    y -= 14;
                }
                pen.rule(y + 8);
                pen.text(50, y - 4, PDType1Font.HELVETICA_BOLD, 9, "Total");
                pen.right(370, y - 4, PDType1Font.HELVETICA_BOLD, 9, kes(hotspot));
                pen.right(460, y - 4, PDType1Font.HELVETICA_BOLD, 9, kes(pppoe));

                y -= 40;
                pen.text(50, y, PDType1Font.HELVETICA_BOLD, 11, "System fee");
                y -= 18;
                pen.text(50, y, PDType1Font.HELVETICA, 10, "Hotspot and TV revenue " + kes(h.hotspotGross()));
                pen.right(545, y, PDType1Font.HELVETICA, 10, kes(h.hotspotFee()));
                y -= 15;
                pen.text(50, y, PDType1Font.HELVETICA, 10, "PPPoE customers who paid in the month: " + h.pppoePayers());
                pen.right(545, y, PDType1Font.HELVETICA, 10, kes(h.pppoeFee()));
                pen.rule(y - 7);
                y -= 22;
                pen.text(50, y, PDType1Font.HELVETICA_BOLD, 12, "Total due");
                pen.right(545, y, PDType1Font.HELVETICA_BOLD, 12, kes(h.total()));

                y -= 30;
                if (dates != null && dates[0] != null) {
                    pen.text(50, y, PDType1Font.HELVETICA, 10, "Due by " + dates[0].format(DAY)
                            + (dates[1] != null ? ". Service on these routers is suspended from " + dates[1].format(DAY)
                            + " while it is unpaid." : "."));
                    y -= 15;
                    pen.text(50, y, PDType1Font.HELVETICA, 10, "Pay from your investor page (Pay the system fee) and quote "
                            + h.number() + ".");
                } else {
                    pen.text(50, y, PDType1Font.HELVETICA, 10, "Nothing is due for this month.");
                }

                pen.text(50, 60, PDType1Font.HELVETICA, 8, "Hotspot and TV are charged on the revenue credited to you while you"
                        + " held each router; PPPoE per customer who paid in the month.");
                pen.text(50, 48, PDType1Font.HELVETICA, 8, "Generated " + LocalDate.now(EAT).format(DAY)
                        + ". The figures are those of the issued statement and do not change afterwards.");
            }
            document.save(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new ApiException("The statement PDF could not be made", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    /** Revenue credited under the agreement in the month, per router: hotspot and TV, PPPoE, payers. */
    private List<RouterLine> routers(InvestorAgreement agreement, YearMonth period) {
        Map<Long, BigDecimal[]> amounts = new LinkedHashMap<>();
        Map<Long, String> names = new LinkedHashMap<>();
        jdbc.query("""
                SELECT ap.router_id, COALESCE(nd.name, 'Router ' || ap.router_id), ap.service_type, -SUM(ap.amount)
                  FROM account_postings ap LEFT JOIN network_device nd ON nd.id = ap.router_id
                 WHERE ap.investor_agreement_id = ? AND ap.occurred_at >= ? AND ap.occurred_at < ? AND %s
                 GROUP BY ap.router_id, nd.name, ap.service_type
                 ORDER BY 2
                """.formatted(REVENUE), rs -> {
            long router = rs.getLong(1);
            names.putIfAbsent(router, rs.getString(2));
            BigDecimal[] a = amounts.computeIfAbsent(router, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            int i = "PPPOE".equals(rs.getString(3)) ? 1 : 0;
            a[i] = a[i].add(rs.getBigDecimal(4));
        }, agreement.getId(), Timestamp.valueOf(period.atDay(1).atStartOfDay()),
                Timestamp.valueOf(period.plusMonths(1).atDay(1).atStartOfDay()));
        Map<Long, Integer> payers = billing.pppoePayersByRouter(agreement, period);
        payers.keySet().forEach(r -> {
            if (!names.containsKey(r)) {
                names.put(r, jdbc.query("SELECT name FROM network_device WHERE id = ?",
                        rs -> rs.next() ? rs.getString(1) : "Router " + r, r));
                amounts.put(r, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            }
        });
        List<RouterLine> lines = new ArrayList<>();
        names.forEach((router, name) -> lines.add(new RouterLine(name, amounts.get(router)[0], amounts.get(router)[1],
                payers.getOrDefault(router, 0))));
        return lines;
    }

    /** Writes on one page; text is reduced to what the built-in Helvetica can draw. */
    private static final class Pen implements AutoCloseable {
        private final PDPageContentStream content;

        Pen(PDDocument document, PDPage page) throws IOException {
            this.content = new PDPageContentStream(document, page);
        }

        void text(float x, float y, PDFont font, float size, String value) throws IOException {
            content.beginText();
            content.setFont(font, size);
            content.newLineAtOffset(x, y);
            content.showText(safe(value));
            content.endText();
        }

        void right(float x, float y, PDFont font, float size, String value) throws IOException {
            String text = safe(value);
            text(x - font.getStringWidth(text) / 1000 * size, y, font, size, text);
        }

        void rule(float y) throws IOException {
            content.setLineWidth(0.5f);
            content.moveTo(50, y);
            content.lineTo(545, y);
            content.stroke();
        }

        @Override
        public void close() throws IOException {
            content.close();
        }
    }

    /** Helvetica (WinAnsi) draws Latin-1 only: anything else becomes '?', line breaks a space. */
    static String safe(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            out.append(c == '\n' || c == '\r' || c == '\t' ? ' ' : (c >= 32 && c <= 126) || (c >= 160 && c <= 255) ? c : '?');
        }
        return out.toString();
    }

    static String kes(BigDecimal value) {
        return "KSh " + String.format(Locale.ENGLISH, "%,.2f",
                (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP));
    }

    private static String plain(BigDecimal value) {
        return value == null ? "0" : value.stripTrailingZeros().toPlainString();
    }

    private static String nz(String value) {
        return value == null ? "-" : value;
    }

    private static String join(String a, String b) {
        return String.join(" - ", java.util.stream.Stream.of(a, b).filter(v -> v != null && !v.isBlank()).toList());
    }
}
