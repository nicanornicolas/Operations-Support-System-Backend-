package com.ikonex.ibs_api.finance.statement.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.domain.session.entity.ServiceCredit;
import com.ikonex.ibs_api.domain.session.repository.ServiceCreditRepository;
import com.ikonex.ibs_api.finance.refund.entity.Refund;
import com.ikonex.ibs_api.finance.refund.enums.RefundStatus;
import com.ikonex.ibs_api.finance.refund.repository.RefundRepository;
import com.ikonex.ibs_api.finance.statement.dto.StatementLineItem;
import com.ikonex.ibs_api.finance.statement.dto.StatementResponse;
import com.ikonex.ibs_api.finance.statement.entity.Statement;
import com.ikonex.ibs_api.finance.statement.repository.StatementRepository;
import com.ikonex.ibs_api.finance.writeoff.entity.WriteOff;
import com.ikonex.ibs_api.finance.writeoff.enums.WriteOffStatus;
import com.ikonex.ibs_api.finance.writeoff.repository.WriteOffRepository;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StatementService {

    private final StatementRepository statementRepository;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final TriggerPaymentRepository triggerPaymentRepository;
    private final ServiceCreditRepository serviceCreditRepository;
    private final RefundRepository refundRepository;
    private final WriteOffRepository writeOffRepository;
    private final com.ikonex.ibs_api.security.service.ScopedQueryService scopedQueryService;

    @Transactional
    public StatementResponse generateStatement(UUID customerId, LocalDate startDate, LocalDate endDate) {
        validateDateRange(startDate, endDate);
        String customerCompany = requireCustomerInCallerCompany(customerId);

        List<StatementLineItem> lineItems = buildLineItems(customerId, startDate, endDate);
        BigDecimal totalPayments = lineItems.stream()
                .map(StatementLineItem::getPayment)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        BigDecimal totalCharges = lineItems.stream()
                .map(StatementLineItem::getCharge)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        UserPrincipal currentUser = SecurityUtils.getCurrentUser();
        Statement statement = Statement.builder()
                .customerId(customerId)
                .startDate(startDate)
                .endDate(endDate)
                .totalCharges(totalCharges)
                .totalPayments(totalPayments)
                .balanceDue(totalCharges.subtract(totalPayments).setScale(2, RoundingMode.HALF_UP))
                .stationId(currentUser != null ? currentUser.getStationId() : null)
                // the statement belongs to the customer's company, whoever generates it
                .companyId(customerCompany)
                .build();

        Statement saved = statementRepository.save(statement);
        saved.setPdfUrl("/api/v1/statements/" + saved.getId() + "/download");
        saved = statementRepository.save(saved);

        return toResponse(saved, lineItems);
    }

    @Transactional
    public StatementResponse generateMonthlyStatement(UUID customerId, YearMonth yearMonth) {
        if (yearMonth == null) {
            throw new ApiException("yearMonth is required", HttpStatus.BAD_REQUEST);
        }
        return generateStatement(customerId, yearMonth.atDay(1), yearMonth.atEndOfMonth());
    }

    @Transactional(readOnly = true)
    public byte[] downloadStatement(UUID statementId) {
        // R-05: statement downloads must honor RLS — never look up a statement
        // outside the caller's company/station scope. The explicit <Statement>
        // type witness pins the generic aggregation so javac never infers
        // Specification<Object> from the (null, null) arguments.
        Specification<Statement> rlsSpec =
                scopedQueryService.<Statement>buildScopeSpecification(null, null)
                        .and((root, query, cb) -> cb.equal(root.get("id"), statementId));
        Statement statement = statementRepository.findOne(rlsSpec)
                .orElseThrow(() -> new ApiException("Statement not found", HttpStatus.NOT_FOUND));
        return renderPdf(toResponse(statement, buildLineItems(statement.getCustomerId(), statement.getStartDate(), statement.getEndDate())));
    }

    @Transactional(readOnly = true)
    public Page<StatementResponse> getStatementsByCustomer(UUID customerId, Specification<Statement> rlsSpec, Pageable pageable) {
        requireCustomerInCallerCompany(customerId);
        Specification<Statement> customerSpec = (root, query, cb) -> cb.equal(root.get("customerId"), customerId);
        Specification<Statement> combined = Specification.where(rlsSpec).and(customerSpec);
        return statementRepository.findAll(combined, pageable).map(statement -> toResponse(statement, null));
    }

    private List<StatementLineItem> buildLineItems(UUID customerId, LocalDate startDate, LocalDate endDate) {
        LocalDateTime start = startDate.atStartOfDay();
        LocalDateTime end = endDate.atTime(LocalTime.MAX);
        List<StatementLineItem> items = new ArrayList<>();
        
        // 1. PPPoE payments
        List<PppoePayment> pppoePayments = pppoePaymentRepository.findByCustomerIdAndCreatedAtBetween(customerId, start, end);
        for (PppoePayment p : pppoePayments) {
            if (p.getStatus() == PppoePaymentStatus.COMPLETED) {
                items.add(StatementLineItem.builder()
                    .date(p.getCreatedAt().toLocalDate())
                    .description("PPPoE Payment - " + p.getMpesaReceipt())
                    .charge(BigDecimal.ZERO)
                    .payment(p.getAmount())
                    .build());
            }
        }
        
        // 2. Hotspot/Trigger payments (requires V41 migration)
        List<TriggerPayment> triggerPayments = triggerPaymentRepository.findByCustomerIdAndDatecreatedBetween(customerId, start, end);
        for (TriggerPayment t : triggerPayments) {
            if (Boolean.TRUE.equals(t.getIssuccessfull())) {
                items.add(StatementLineItem.builder()
                    .date(t.getDatecreated().toLocalDate())
                    .description("Hotspot Payment - " + t.getMpesaReceipt())
                    .charge(BigDecimal.ZERO)
                    .payment(t.getAmount())
                    .build());
            }
        }
        
        // 3. Service credits
        List<ServiceCredit> credits = serviceCreditRepository.findByCustomerId(customerId);
        for (ServiceCredit c : credits) {
            if (c.getCreatedAt().isAfter(start) && c.getCreatedAt().isBefore(end)) {
                items.add(StatementLineItem.builder()
                    .date(c.getCreatedAt().toLocalDate())
                    .description("Service Credit - " + c.getCreditReason())
                    .charge(c.getCreditAmount().negate())
                    .payment(BigDecimal.ZERO)
                    .build());
            }
        }
        
        // 4. Refunds
        List<Refund> refunds = refundRepository.findByCustomerIdAndStatusAndCreatedAtBetween(
            customerId, RefundStatus.PROCESSED, start, end);
        for (Refund r : refunds) {
            items.add(StatementLineItem.builder()
                .date(r.getProcessedAt().toLocalDate())
                .description("Refund - " + r.getReason())
                .charge(r.getAmount().negate())
                .payment(BigDecimal.ZERO)
                .build());
        }

        // 5. Write-offs
        List<WriteOff> writeOffs = writeOffRepository.findByCustomerIdAndStatusAndCreatedAtBetween(
            customerId, WriteOffStatus.PROCESSED, start, end);
        for (WriteOff w : writeOffs) {
            items.add(StatementLineItem.builder()
                .date(w.getProcessedAt().toLocalDate())
                .description("Write-off - " + w.getReason())
                .charge(w.getAmount().negate())
                .payment(BigDecimal.ZERO)
                .build());
        }
        
        items.sort(Comparator.comparing(StatementLineItem::getDate));
        return items;
    }

    private byte[] renderPdf(StatementResponse response) {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                float y = 740;
                content.beginText();
                content.setFont(PDType1Font.HELVETICA_BOLD, 16);
                content.newLineAtOffset(50, y);
                content.showText("Customer Statement");
                content.endText();

                y -= 30;
                y = writeLine(content, y, "Statement ID: " + response.getId());
                y = writeLine(content, y, "Customer ID: " + response.getCustomerId());
                y = writeLine(content, y, "Period: " + response.getStartDate() + " to " + response.getEndDate());
                y = writeLine(content, y, "Total charges: " + response.getTotalCharges());
                y = writeLine(content, y, "Total payments: " + response.getTotalPayments());
                y = writeLine(content, y, "Balance due: " + response.getBalanceDue());
                y -= 15;
                y = writeLine(content, y, "Date       Type       Charge       Payment       Description");
                for (StatementLineItem item : response.getLineItems()) {
                    if (y < 70) break;
                    String line = "%s  %s  %s  %s  %s".formatted(
                            item.getDate(), item.getType(), item.getCharge(), item.getPayment(), truncate(item.getDescription(), 45));
                    y = writeLine(content, y, line);
                }
            }
            document.save(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new ApiException("Failed to generate statement PDF", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private float writeLine(PDPageContentStream content, float y, String text) throws IOException {
        content.beginText();
        content.setFont(PDType1Font.HELVETICA, 10);
        content.newLineAtOffset(50, y);
        content.showText(text.replace('\n', ' '));
        content.endText();
        return y - 16;
    }

    private StatementResponse toResponse(Statement statement, List<StatementLineItem> lineItems) {
        return StatementResponse.builder()
                .id(statement.getId())
                .customerId(statement.getCustomerId())
                .startDate(statement.getStartDate())
                .endDate(statement.getEndDate())
                .pdfUrl(statement.getPdfUrl())
                .totalCharges(scale(statement.getTotalCharges()))
                .totalPayments(scale(statement.getTotalPayments()))
                .balanceDue(scale(statement.getBalanceDue()))
                .createdAt(statement.getCreatedAt())
                .stationId(statement.getStationId())
                .companyId(statement.getCompanyId())
                .lineItems(lineItems)
                .build();
    }

    private void validateDateRange(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null) {
            throw new ApiException("startDate and endDate are required", HttpStatus.BAD_REQUEST);
        }
        if (endDate.isBefore(startDate)) {
            throw new ApiException("endDate cannot be before startDate", HttpStatus.BAD_REQUEST);
        }
    }

    /**
     * The company of the customer's PPPoE account(s). A customer of another company is
     * "not found", the same answer as one that does not exist (D-11): a statement lists
     * payments, refunds and write-offs, so it must never be built for another company.
     */
    private String requireCustomerInCallerCompany(UUID customerId) {
        if (customerId == null) {
            throw new ApiException("customerId is required", HttpStatus.BAD_REQUEST);
        }
        List<String> companies = pppoeAccountRepository.findByCustomerId(customerId).stream()
                .map(account -> account.getCompanyId())
                .filter(company -> company != null && !company.isBlank())
                .map(String::toUpperCase)
                .distinct()
                .toList();
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        if (companies.size() != 1 || (scope != null && !scope.equalsIgnoreCase(companies.get(0)))) {
            throw new ApiException("Customer not found for statement: " + customerId, HttpStatus.NOT_FOUND);
        }
        return companies.get(0);
    }

    private BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private String truncate(String value, int length) {
        if (value == null || value.length() <= length) return value;
        return value.substring(0, length - 3) + "...";
    }
}
