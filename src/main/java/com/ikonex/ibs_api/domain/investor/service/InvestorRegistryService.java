package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AccountView;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AgreementRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AgreementUpdateRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AgreementView;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AssignRouterRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AssignmentView;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.CompanyLink;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.InvestorDetail;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.InvestorParty;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.InvestorRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.InvestorSummary;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.RuleRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.RuleView;
import com.ikonex.ibs_api.domain.investor.entity.AgreementStatus;
import com.ikonex.ibs_api.domain.investor.entity.Investor;
import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.entity.RevenueShareRule;
import com.ikonex.ibs_api.domain.investor.entity.RouterOwnershipHistory;
import com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository;
import com.ikonex.ibs_api.domain.investor.repository.InvestorRepository;
import com.ikonex.ibs_api.domain.investor.repository.RevenueShareRuleRepository;
import com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Sets an investor up: the register, the link to a company, agreements with their charge
 * rules, and which routers the investor owns.
 *
 * <p>Who may do what (owner decision, 2026-10-06): only a SYSADMIN registers investors,
 * links them to a company and writes agreements. A SYSADMIN or a company admin assigns
 * routers, and a company admin only inside their own company.</p>
 *
 * <p>The register itself belongs to the platform. Everything below it (link, agreement,
 * rules, ownership) belongs to one company, so a SYSADMIN works on those with a company
 * selected, like any other company record.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InvestorRegistryService {

    private static final String AUDIT_MODULE = "Investors";

    private final InvestorRepository investorRepository;
    private final InvestorAgreementRepository agreementRepository;
    private final RevenueShareRuleRepository ruleRepository;
    private final RouterOwnershipHistoryRepository ownershipRepository;
    private final JdbcTemplate jdbcTemplate;
    private final CompanyAssignment companyAssignment;
    private final CompanyAccess companyAccess;
    private final TenantRegistry tenantRegistry;
    private final AuditLogService auditLogService;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyWork companyWork;

    /** The fee balances shown on the list; absent in unit tests that build this by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.domain.platformfee.PlatformFeeService platformFees;

    // ------------------------------------------------------------------ register

    @Transactional(readOnly = true)
    public List<InvestorSummary> listInvestors() {
        return listInvestors(null);
    }

    /** The register; with a month, each row also carries that statement month's figures. */
    @Transactional(readOnly = true)
    public List<InvestorSummary> listInvestors(java.time.YearMonth month) {
        UUID tenant = visibleTenantOrNull();
        Map<UUID, com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.MonthFees> monthly =
                month == null ? Map.of() : monthFeesByInvestor(tenant, month);
        // a company's own standing account (kind COMPANY) is not an investor and is not listed
        String where = tenant == null ? " WHERE i.kind = 'INVESTOR'" :
                " WHERE i.kind = 'INVESTOR' AND EXISTS (SELECT 1 FROM company_investors ci WHERE ci.investor_id = i.id AND ci.tenant_id = ?)";
        Object[] args = tenant == null ? new Object[0] : new Object[]{tenant};
        Map<UUID, List<CompanyLink>> links = companyLinks(tenant, null);
        Map<UUID, com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.Fees> fees = feesByInvestor(tenant);
        boolean platform = SecurityUtils.isPlatformAdmin();
        String tenantFilter = tenant == null ? "" : " AND x.tenant_id = '" + tenant + "'";
        return jdbcTemplate.query("""
                SELECT i.id, i.code, i.legal_name, i.contact_name, i.phone, i.email, i.status,
                       (SELECT count(*) FROM investor_agreements x WHERE x.investor_id = i.id AND x.status = 'ACTIVE'%1$s) AS agreements,
                       (SELECT count(*) FROM router_ownership_history x WHERE x.investor_id = i.id AND x.end_date IS NULL%1$s) AS routers,
                       (SELECT count(*) FROM users u WHERE u.investor_id = i.id AND u.deleted_at IS NULL) AS accounts
                  FROM investors i%2$s
                 ORDER BY i.legal_name
                """.formatted(tenantFilter, where),
                (rs, n) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new InvestorSummary(id, rs.getString("code"), rs.getString("legal_name"),
                            rs.getString("contact_name"), rs.getString("phone"), rs.getString("email"),
                            rs.getString("status"), links.getOrDefault(id, List.of()),
                            rs.getInt("agreements"), rs.getInt("routers"), platform ? rs.getInt("accounts") : 0,
                            fees.getOrDefault(id, com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.Fees.NONE),
                            month == null ? null : monthly.getOrDefault(id, noStatement(month)));
                }, args);
    }

    /** The months that have statements (in the one company, when narrowed), newest first. */
    @Transactional(readOnly = true)
    public List<String> statementMonths() {
        UUID tenant = visibleTenantOrNull();
        return jdbcTemplate.queryForList("""
                SELECT DISTINCT s.period_year_month FROM investor_billing_snapshots s
                  JOIN investors i ON i.id = s.investor_id AND i.kind = 'INVESTOR'
                 WHERE (CAST(? AS uuid) IS NULL OR s.company_id = CAST(? AS uuid))
                 ORDER BY 1 DESC
                """, String.class, tenant == null ? null : tenant.toString(), tenant == null ? null : tenant.toString());
    }

    private static com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.MonthFees noStatement(java.time.YearMonth month) {
        return new com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.MonthFees(month.toString(), false,
                java.math.BigDecimal.ZERO, 0, java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO,
                java.math.BigDecimal.ZERO, "GOOD", null, null);
    }

    /**
     * Each investor's figures for one statement month: revenue and paying PPPoE customers from
     * that month's statements, and the month's charge, the part payments have covered and the
     * rest, from the fee register (in the one company, when narrowed).
     */
    private Map<UUID, com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.MonthFees> monthFeesByInvestor(
            UUID tenant, java.time.YearMonth month) {
        record Statement(java.math.BigDecimal revenue, int customers) { }
        Map<UUID, Statement> statements = new LinkedHashMap<>();
        String tenantText = tenant == null ? null : tenant.toString();
        jdbcTemplate.query("""
                SELECT s.investor_id, SUM(s.hotspot_gross_revenue), SUM(s.active_pppoe_subscribers)
                  FROM investor_billing_snapshots s
                 WHERE s.period_year_month = ?
                   AND (CAST(? AS uuid) IS NULL OR s.company_id = CAST(? AS uuid))
                 GROUP BY s.investor_id
                """, rs -> {
            statements.put(rs.getObject(1, UUID.class), new Statement(rs.getBigDecimal(2), rs.getInt(3)));
        }, month.toString(), tenantText, tenantText);
        Map<UUID, List<com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.MonthShare>> shares = new LinkedHashMap<>();
        if (platformFees != null) {
            Map<UUID, UUID> investorOf = new LinkedHashMap<>();
            jdbcTemplate.query("""
                    SELECT a.id, a.investor_id FROM investor_agreements a
                     WHERE a.kind = 'INVESTOR' AND (CAST(? AS uuid) IS NULL OR a.tenant_id = CAST(? AS uuid))
                    """, rs -> {
                investorOf.put(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class));
            }, tenantText, tenantText);
            platformFees.monthShares(tenant, month).forEach((agreement, share) -> {
                UUID investor = investorOf.get(agreement);
                if (investor != null) {
                    shares.computeIfAbsent(investor, k -> new ArrayList<>()).add(share);
                }
            });
        }
        Map<UUID, com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.MonthFees> result = new LinkedHashMap<>();
        java.util.Set<UUID> investors = new java.util.LinkedHashSet<>(statements.keySet());
        investors.addAll(shares.keySet());
        for (UUID investor : investors) {
            Statement statement = statements.get(investor);
            result.put(investor, summarizeMonth(month, statement != null || shares.containsKey(investor),
                    statement == null ? java.math.BigDecimal.ZERO : statement.revenue(),
                    statement == null ? 0 : statement.customers(), shares.getOrDefault(investor, List.of())));
        }
        return result;
    }

    static com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.MonthFees summarizeMonth(
            java.time.YearMonth month, boolean statement, java.math.BigDecimal revenue, int customers,
            List<com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.MonthShare> shares) {
        java.math.BigDecimal charged = java.math.BigDecimal.ZERO, paid = java.math.BigDecimal.ZERO,
                outstanding = java.math.BigDecimal.ZERO;
        List<String> order = List.of("GOOD", "DUE", "OVERDUE", "SUSPENDED");
        String standing = "GOOD";
        java.time.LocalDate due = null, suspend = null;
        for (var s : shares) {
            charged = charged.add(s.charged());
            paid = paid.add(s.paid());
            outstanding = outstanding.add(s.outstanding());
            if (s.dueDate() != null && (due == null || s.dueDate().isBefore(due))) {
                due = s.dueDate();
                suspend = s.suspendDate();
            }
            if (order.indexOf(s.status()) > order.indexOf(standing)) {
                standing = s.status();
            }
        }
        return new com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.MonthFees(month.toString(), statement,
                revenue == null ? java.math.BigDecimal.ZERO : revenue, customers, charged, paid, outstanding,
                standing, due, suspend);
    }

    /** Each investor's fee figures, summed over its investor agreements (in the one company, when narrowed). */
    private Map<UUID, com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.Fees> feesByInvestor(UUID tenant) {
        if (platformFees == null) {
            return Map.of();
        }
        Map<UUID, List<com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.AgreementBalance>> byInvestor = new LinkedHashMap<>();
        platformFees.balances(tenant, null).stream().filter(b -> "INVESTOR".equals(b.kind()))
                .forEach(b -> byInvestor.computeIfAbsent(b.investorId(), k -> new ArrayList<>()).add(b));
        Map<UUID, com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.Fees> result = new LinkedHashMap<>();
        byInvestor.forEach((investor, list) -> result.put(investor, summarize(list)));
        return result;
    }

    static com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.Fees summarize(
            List<com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.AgreementBalance> balances) {
        java.math.BigDecimal charged = java.math.BigDecimal.ZERO, paid = java.math.BigDecimal.ZERO,
                outstanding = java.math.BigDecimal.ZERO;
        List<com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.OwingAgreement> owing = new ArrayList<>();
        List<String> order = List.of("GOOD", "DUE", "OVERDUE", "SUSPENDED");
        String standing = "GOOD";
        java.time.LocalDate due = null, suspend = null;
        for (var b : balances) {
            charged = charged.add(b.charged());
            paid = paid.add(b.paid());
            if (b.balance().signum() > 0) {
                outstanding = outstanding.add(b.balance());
                owing.add(new com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.OwingAgreement(b.agreementId(),
                        b.agreementCode(), b.companyCode(), b.companyName(), b.balance(), b.oldestDueDate(), b.feeStatus()));
                if (b.oldestDueDate() != null && (due == null || b.oldestDueDate().isBefore(due))) {
                    due = b.oldestDueDate();
                }
                if (b.suspendDate() != null && (suspend == null || b.suspendDate().isBefore(suspend))) {
                    suspend = b.suspendDate();
                }
            }
            if (order.indexOf(b.feeStatus()) > order.indexOf(standing)) {
                standing = b.feeStatus();
            }
        }
        return new com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.Fees(charged, paid, outstanding, standing,
                due, suspend, owing);
    }

    @Transactional(readOnly = true)
    public InvestorDetail getInvestor(UUID investorId) {
        UUID tenant = visibleTenantOrNull();
        Investor investor = requireVisibleInvestor(investorId, tenant);
        List<AccountView> accounts = SecurityUtils.isPlatformAdmin()
                ? jdbcTemplate.query("""
                        SELECT idxno, username, full_name, COALESCE(isactive, false) AS active
                          FROM users WHERE investor_id = ? AND deleted_at IS NULL ORDER BY username
                        """, (rs, n) -> new AccountView(rs.getLong("idxno"), rs.getString("username"),
                        rs.getString("full_name"), rs.getBoolean("active")), investorId)
                : List.of();
        return new InvestorDetail(investor.getId(), investor.getCode(), investor.getLegalName(),
                investor.getContactName(), investor.getPhone(), investor.getEmail(), investor.getNotes(),
                investor.getStatus(), companyLinks(tenant, investorId).getOrDefault(investorId, List.of()),
                agreements(investorId, tenant), assignments(investorId, null, tenant, false), accounts);
    }

    /** Everything an account can be linked to, for the picker on the staff-account form. */
    @Transactional(readOnly = true)
    public List<InvestorParty> listParties() {
        Map<UUID, List<String>> agreements = new LinkedHashMap<>();
        jdbcTemplate.query("SELECT investor_id, name FROM investor_agreements WHERE status = 'ACTIVE' AND kind = 'INVESTOR' ORDER BY name",
                rs -> {
                    agreements.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(rs.getString(2));
                });
        Map<UUID, List<String>> usernames = new LinkedHashMap<>();
        jdbcTemplate.query("SELECT investor_id, username FROM users WHERE investor_id IS NOT NULL AND deleted_at IS NULL ORDER BY username",
                rs -> {
                    usernames.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(rs.getString(2));
                });
        return investorRepository.findAll().stream()
                .filter(i -> Investor.ACTIVE.equals(i.getStatus()))
                .sorted((a, b) -> a.getLegalName().compareToIgnoreCase(b.getLegalName()))
                .map(i -> new InvestorParty(i.getId(), i.getCode(), i.getLegalName(),
                        agreements.getOrDefault(i.getId(), List.of()), usernames.getOrDefault(i.getId(), List.of())))
                .toList();
    }

    @Transactional
    public InvestorDetail createInvestor(InvestorRequest request) {
        requirePlatformAdmin();
        String name = request.legalName().trim();
        // The register belongs to the platform: checked and written in platform scope even
        // while a company is selected (under row security a company sees only its investors
        // and writes none).
        Investor saved = companyWork.callUnder(null, "investors:register", () -> {
            if (investorRepository.existsByKindAndLegalNameIgnoreCase(Investor.KIND_INVESTOR, name)) {
                throw new ApiException("An investor named \"" + name + "\" is already registered.", HttpStatus.CONFLICT);
            }
            return investorRepository.saveAndFlush(Investor.builder()
                    .legalName(name).contactName(clean(request.contactName())).phone(clean(request.phone()))
                    .email(clean(request.email())).notes(clean(request.notes()))
                    .createdBy(SecurityUtils.getCurrentUsername()).build());
        });
        auditLogService.logPlatform(SecurityUtils.getCurrentUsername(), AUDIT_MODULE, "Register", "CREATE",
                "Registered investor " + saved.getCode() + " " + name, "INVESTOR");
        // registered while working inside one company: link it there, or the new investor
        // would be invisible in that company (and this call would answer "not found")
        UUID selected = visibleTenantOrNull();
        if (selected != null) {
            ensureLinked(saved.getId(), selected);
        }
        return getInvestor(saved.getId());
    }

    @Transactional
    public InvestorDetail updateInvestor(UUID investorId, InvestorRequest request) {
        requirePlatformAdmin();
        // the register is the platform's: read and written in platform scope (see createInvestor)
        Investor investor = companyWork.callUnder(null, "investors:update", () -> {
            Investor found = investorRepository.findById(investorId)
                    .orElseThrow(() -> new ApiException("Investor not found", HttpStatus.NOT_FOUND));
            requireInvestorKind(found);
            String name = request.legalName().trim();
            if (investorRepository.existsByKindAndLegalNameIgnoreCaseAndIdNot(Investor.KIND_INVESTOR, name, investorId)) {
                throw new ApiException("An investor named \"" + name + "\" is already registered.", HttpStatus.CONFLICT);
            }
            if (request.status() != null && !request.status().isBlank()) {
                String status = request.status().trim().toUpperCase();
                if (!Investor.ACTIVE.equals(status) && !Investor.RETIRED.equals(status)) {
                    throw new ApiException("status must be ACTIVE or RETIRED", HttpStatus.BAD_REQUEST);
                }
                if (Investor.RETIRED.equals(status) && ownershipRepository.findByInvestorId(investorId).stream()
                        .anyMatch(o -> o.getEndDate() == null)) {
                    throw new ApiException("This investor still owns routers. End those assignments first.", HttpStatus.CONFLICT);
                }
                found.setStatus(status);
            }
            found.setLegalName(name);
            found.setContactName(clean(request.contactName()));
            found.setPhone(clean(request.phone()));
            found.setEmail(clean(request.email()));
            found.setNotes(clean(request.notes()));
            return investorRepository.saveAndFlush(found);
        });
        auditLogService.logPlatform(SecurityUtils.getCurrentUsername(), AUDIT_MODULE, "Register", "UPDATE",
                "Updated investor " + investor.getCode() + " (" + investor.getStatus() + ")", "INVESTOR");
        return getInvestor(investorId);
    }

    /**
     * Removes an investor registered by mistake (owner decision, 2026-10-30). Only an investor
     * with no history may go: no agreement, statement, router ownership, ledger posting, fee
     * entry or fee payment request, and no login that is still in use. Anything else is
     * retired instead, so its money trail stays whole.
     */
    @Transactional
    public void deleteInvestor(UUID investorId) {
        requirePlatformAdmin();
        // the register is the platform's, and the history to check spans every company
        Investor investor = companyWork.callUnder(null, "investors:delete", () -> {
            Investor found = investorRepository.findById(investorId)
                    .orElseThrow(() -> new ApiException("Investor not found", HttpStatus.NOT_FOUND));
            requireInvestorKind(found);
            List<String> history = new ArrayList<>();
            countHistory(history, "investor_agreements", investorId, "agreement(s)");
            countHistory(history, "investor_billing_snapshots", investorId, "month-end statement(s)");
            countHistory(history, "router_ownership_history", investorId, "router assignment(s)");
            countHistory(history, "account_postings", investorId, "ledger posting(s)");
            countHistory(history, "platform_fee_entries", investorId, "system fee entr(ies)");
            countHistory(history, "platform_fee_payment_requests", investorId, "fee payment request(s)");
            if (!history.isEmpty()) {
                throw new ApiException("Investor " + found.getCode() + " has history (" + String.join(", ", history)
                        + ") and cannot be deleted. Retire it instead.", HttpStatus.CONFLICT);
            }
            Integer logins = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM users WHERE investor_id = ? AND deleted_at IS NULL", Integer.class, investorId);
            if (logins != null && logins > 0) {
                throw new ApiException("Investor " + found.getCode() + " still has " + logins
                        + " login(s). Delete them or link them to another investor in System Users first.",
                        HttpStatus.CONFLICT);
            }
            // deleted logins keep their history but no longer point at the investor
            jdbcTemplate.update("UPDATE users SET investor_id = NULL WHERE investor_id = ? AND deleted_at IS NOT NULL",
                    investorId);
            jdbcTemplate.update("DELETE FROM company_investors WHERE investor_id = ?", investorId);
            investorRepository.delete(found);
            investorRepository.flush();
            return found;
        });
        auditLogService.logPlatform(SecurityUtils.getCurrentUsername(), AUDIT_MODULE, "Register", "DELETE",
                "Deleted investor " + investor.getCode() + " " + investor.getLegalName() + " (no history)", "INVESTOR");
    }

    private void countHistory(List<String> history, String table, UUID investorId, String label) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE investor_id = ?", Integer.class, investorId);
        if (count != null && count > 0) {
            history.add(count + " " + label);
        }
    }

    /** A company's own record is kept by the system and is never edited or removed here. */
    private static void requireInvestorKind(Investor investor) {
        if (!Investor.KIND_INVESTOR.equals(investor.getKind())) {
            throw new ApiException("This record stands for the company itself, not an investor. The system keeps it.",
                    HttpStatus.CONFLICT);
        }
    }

    // ------------------------------------------------------------------ company link

    @Transactional
    public InvestorDetail linkCompany(UUID investorId, String requestedCompany) {
        requirePlatformAdmin();
        Investor investor = requireActiveInvestor(investorId);
        String companyCode = companyAssignment.resolveForNewRecord(requestedCompany);
        ensureLinked(investorId, tenantRegistry.getId(companyCode));
        audit("Company link", "CREATE", "Linked investor " + investor.getCode() + " to " + companyCode);
        return getInvestor(investorId);
    }

    @Transactional
    public InvestorDetail unlinkCompany(UUID investorId, String companyCode) {
        requirePlatformAdmin();
        Investor investor = investorRepository.findById(investorId)
                .orElseThrow(() -> new ApiException("Investor not found", HttpStatus.NOT_FOUND));
        String code = companyAssignment.canonicalCode(companyCode);
        UUID tenant = tenantRegistry.getId(code);
        if (!agreementRepository.findByCompanyIdAndInvestorIdAndStatus(tenant, investorId, AgreementStatus.ACTIVE).isEmpty()) {
            throw new ApiException("This investor has an active agreement with " + code + ". End the agreement first.",
                    HttpStatus.CONFLICT);
        }
        jdbcTemplate.update("UPDATE company_investors SET status = 'ENDED' WHERE tenant_id = ? AND investor_id = ?",
                tenant, investorId);
        audit("Company link", "DELETE", "Ended the link of investor " + investor.getCode() + " to " + code);
        return getInvestor(investorId);
    }

    // ------------------------------------------------------------------ agreements and rules

    @Transactional
    public AgreementView createAgreement(UUID investorId, AgreementRequest request) {
        requirePlatformAdmin();
        Investor investor = requireActiveInvestor(investorId);
        String companyCode = companyAssignment.resolveForNewRecord(request.companyCode());
        UUID tenant = tenantRegistry.getId(companyCode);
        if (request.effectiveEndDate() != null && request.effectiveEndDate().isBefore(request.effectiveStartDate())) {
            throw new ApiException("The end date is before the start date.", HttpStatus.BAD_REQUEST);
        }
        ensureLinked(investorId, tenant);
        Long number = jdbcTemplate.queryForObject("SELECT nextval('investor_agreement_code_seq')", Long.class);
        InvestorAgreement agreement = agreementRepository.saveAndFlush(InvestorAgreement.builder()
                .agreementCode("AGR-%06d".formatted(number))
                .companyId(tenant).investorId(investorId).name(request.name().trim())
                .effectiveStartDate(request.effectiveStartDate()).effectiveEndDate(request.effectiveEndDate())
                .status(AgreementStatus.ACTIVE).build());
        if (request.rules() == null || request.rules().isEmpty()) {
            saveStandardRules(agreement.getId(), tenant);
        } else {
            saveRules(agreement.getId(), request.rules());
        }
        audit("Agreement", "CREATE", "Agreement " + agreement.getAgreementCode() + " \"" + agreement.getName()
                + "\" for investor " + investor.getCode() + " with " + companyCode);
        // the routers chosen with the agreement are owned from its first day; one refused router
        // refuses the whole agreement, so nothing is left half made
        if (request.routerIds() != null) {
            LocalDateTime ownedFrom = agreement.getEffectiveStartDate().atStartOfDay();
            request.routerIds().stream().filter(Objects::nonNull).distinct()
                    .forEach(routerId -> assignUnder(agreement, routerId, ownedFrom, null));
        }
        return agreementView(agreement);
    }

    @Transactional
    public AgreementView updateAgreement(UUID agreementId, AgreementUpdateRequest request) {
        requirePlatformAdmin();
        InvestorAgreement agreement = requireAgreement(agreementId);
        if (request.name() != null && !request.name().isBlank()) {
            agreement.setName(request.name().trim());
        }
        boolean terminate = request.status() != null && "TERMINATED".equalsIgnoreCase(request.status().trim());
        if (terminate && agreement.getStatus() != AgreementStatus.TERMINATED) {
            if (!ownershipRepository.findByAgreementIdAndEndDateIsNull(agreementId).isEmpty()) {
                throw new ApiException("Routers are still assigned under this agreement. End those assignments first.",
                        HttpStatus.CONFLICT);
            }
            agreement.setStatus(AgreementStatus.TERMINATED);
            if (request.effectiveEndDate() == null && agreement.getEffectiveEndDate() == null) {
                agreement.setEffectiveEndDate(BusinessTime.nowEat().toLocalDate());
            }
        }
        if (request.effectiveEndDate() != null) {
            if (request.effectiveEndDate().isBefore(agreement.getEffectiveStartDate())) {
                throw new ApiException("The end date is before the start date.", HttpStatus.BAD_REQUEST);
            }
            agreement.setEffectiveEndDate(request.effectiveEndDate());
        }
        agreementRepository.saveAndFlush(agreement);
        audit("Agreement", "UPDATE", "Agreement " + agreement.getAgreementCode() + " updated (" + agreement.getStatus() + ")");
        return agreementView(agreement);
    }

    /** Replaces the agreement's charge rules. Month-end statements already issued keep their figures. */
    @Transactional
    public AgreementView replaceRules(UUID agreementId, List<RuleRequest> rules) {
        requirePlatformAdmin();
        InvestorAgreement agreement = requireAgreement(agreementId);
        List<RevenueShareRule> current = ruleRepository.findByAgreementIdAndIsActiveTrue(agreementId);
        current.forEach(r -> r.setIsActive(false));
        ruleRepository.saveAllAndFlush(current);
        saveRules(agreementId, rules);
        audit("Agreement", "UPDATE", "Charge rules of agreement " + agreement.getAgreementCode() + " replaced ("
                + (rules == null ? 0 : rules.size()) + " rule(s))");
        return agreementView(agreement);
    }

    // ------------------------------------------------------------------ router ownership

    @Transactional(readOnly = true)
    public List<AssignmentView> listAssignments(Long routerId, UUID investorId, boolean currentOnly) {
        return assignments(investorId, routerId, visibleTenantOrNull(), currentOnly);
    }

    @Transactional
    public AssignmentView assignRouter(AssignRouterRequest request) {
        InvestorAgreement agreement = requireAgreement(request.agreementId());
        if (agreement.getStatus() != AgreementStatus.ACTIVE) {
            throw new ApiException("Agreement " + agreement.getAgreementCode() + " has ended.", HttpStatus.CONFLICT);
        }
        requireActiveInvestor(agreement.getInvestorId());
        LocalDateTime start = request.startDate() != null ? request.startDate() : BusinessTime.nowEat();
        UUID savedId = assignUnder(agreement, request.routerId(), start, request.notes());
        return assignments(null, null, null, false).stream()
                .filter(a -> a.id().equals(savedId)).findFirst().orElseThrow();
    }

    /** Records the agreement's investor as the router's owner from {@code start}; the new record's id. */
    private UUID assignUnder(InvestorAgreement agreement, Long routerId, LocalDateTime start, String notes) {
        UUID routerTenant = jdbcTemplate.query("SELECT tenant_id FROM network_device WHERE id = ?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, routerId);
        // a router of another company is "not found", like every other record of another company
        if (routerTenant == null || !routerTenant.equals(agreement.getCompanyId())) {
            throw new ApiException("Router not found in the agreement's company.", HttpStatus.NOT_FOUND);
        }
        if (start.toLocalDate().isBefore(agreement.getEffectiveStartDate())) {
            throw new ApiException("The agreement starts on " + agreement.getEffectiveStartDate()
                    + "; ownership cannot start before it.", HttpStatus.BAD_REQUEST);
        }
        ownershipRepository.findByRouterIdAndEndDateIsNull(routerId).ifPresent(current -> {
            throw new ApiException(routerLabel(routerId) + " already has an owner since "
                    + current.getStartDate().toLocalDate() + ". End that assignment first.", HttpStatus.CONFLICT);
        });
        RouterOwnershipHistory saved;
        try {
            saved = ownershipRepository.saveAndFlush(RouterOwnershipHistory.builder()
                    .routerId(routerId).investorId(agreement.getInvestorId())
                    .agreementId(agreement.getId()).startDate(start).notes(clean(notes))
                    .createdBy(SecurityUtils.getCurrentUsername()).build());
        } catch (DataIntegrityViolationException e) {
            // the database rule: one owner per router at a time
            throw new ApiException(routerLabel(routerId) + " already has an owner in that period.", HttpStatus.CONFLICT);
        }
        int credited = creditEarlierRevenue(agreement, routerId, start);
        audit("Router ownership", "CREATE", "Router " + routerId + " assigned under agreement "
                + agreement.getAgreementCode() + " from " + start
                + (credited > 0 ? "; " + credited + " ledger line(s) already posted since then credited to the investor" : ""));
        return saved.getId();
    }

    /**
     * Owner decision, 2026-10-30: an ownership dated in the past also takes the router's revenue
     * already posted since that date. Payments are stamped with the router's owner when they are
     * posted, so an assignment saved at 14:00 but owned from midnight left the morning's sales
     * with the company. Only lines with no investor yet are taken, and never in a month that
     * already has a month-end statement: a statement once issued keeps its figures.
     *
     * @return the ledger lines credited to the investor
     */
    private int creditEarlierRevenue(InvestorAgreement agreement, Long routerId, LocalDateTime start) {
        LocalDateTime from = laterOf(start, firstUnbilledMoment(agreement.getCompanyId()));
        return jdbcTemplate.update("""
                UPDATE account_postings SET investor_id = ?, investor_agreement_id = ?
                 WHERE router_id = ? AND company_id = ? AND investor_id IS NULL AND occurred_at >= ?
                """, agreement.getInvestorId(), agreement.getId(), routerId,
                tenantRegistry.getCode(agreement.getCompanyId()), Timestamp.valueOf(from));
    }

    /**
     * The other side of {@link #creditEarlierRevenue}: an ownership ended at a past moment gives
     * the revenue posted since then back to the company, again only in months not yet billed.
     *
     * @return the ledger lines given back
     */
    private int releaseLaterRevenue(InvestorAgreement agreement, Long routerId, LocalDateTime end) {
        LocalDateTime from = laterOf(end, firstUnbilledMoment(agreement.getCompanyId()));
        return jdbcTemplate.update("""
                UPDATE account_postings SET investor_id = NULL, investor_agreement_id = NULL
                 WHERE router_id = ? AND company_id = ? AND investor_agreement_id = ? AND occurred_at >= ?
                """, routerId, tenantRegistry.getCode(agreement.getCompanyId()), agreement.getId(),
                Timestamp.valueOf(from));
    }

    /** The first day of the month after the company's latest month-end statement; null when it has none. */
    private LocalDateTime firstUnbilledMoment(UUID tenant) {
        String lastBilled = jdbcTemplate.query(
                "SELECT max(period_year_month) FROM investor_billing_snapshots WHERE company_id = ?",
                rs -> rs.next() ? rs.getString(1) : null, tenant);
        return lastBilled == null ? null
                : java.time.YearMonth.parse(lastBilled).plusMonths(1).atDay(1).atStartOfDay();
    }

    private static LocalDateTime laterOf(LocalDateTime a, LocalDateTime b) {
        return b == null || a.isAfter(b) ? a : b;
    }

    /** "Router <name>" for a refusal that may be about one of several routers, "This router" without a name. */
    private String routerLabel(Long routerId) {
        String name = jdbcTemplate.query("SELECT name FROM network_device WHERE id = ?",
                rs -> rs.next() ? rs.getString(1) : null, routerId);
        return name != null && !name.isBlank() ? "Router " + name.trim() : "This router";
    }

    @Transactional
    public AssignmentView endAssignment(UUID assignmentId, LocalDateTime requestedEnd) {
        RouterOwnershipHistory ownership = ownershipRepository.findById(assignmentId)
                .orElseThrow(() -> new ApiException("Assignment not found", HttpStatus.NOT_FOUND));
        InvestorAgreement agreement = requireAgreement(ownership.getAgreementId());
        if (ownership.getEndDate() != null) {
            throw new ApiException("This assignment already ended on " + ownership.getEndDate().toLocalDate() + ".",
                    HttpStatus.CONFLICT);
        }
        LocalDateTime end = requestedEnd != null ? requestedEnd : BusinessTime.nowEat();
        if (!end.isAfter(ownership.getStartDate())) {
            throw new ApiException("The end must be after the start (" + ownership.getStartDate() + ").",
                    HttpStatus.BAD_REQUEST);
        }
        ownership.setEndDate(end);
        ownership.setEndedBy(SecurityUtils.getCurrentUsername());
        ownershipRepository.saveAndFlush(ownership);
        int released = releaseLaterRevenue(agreement, ownership.getRouterId(), end);
        audit("Router ownership", "UPDATE", "Ownership of router " + ownership.getRouterId() + " under agreement "
                + agreement.getAgreementCode() + " ended at " + end
                + (released > 0 ? "; " + released + " ledger line(s) posted since then given back to the company" : ""));
        return assignments(null, null, null, false).stream()
                .filter(a -> a.id().equals(assignmentId)).findFirst().orElseThrow();
    }

    // ------------------------------------------------------------------ helpers

    /** The agreement, or "not found" when it belongs to a company the caller may not touch. */
    private InvestorAgreement requireAgreement(UUID agreementId) {
        InvestorAgreement agreement = agreementRepository.findById(agreementId)
                .orElseThrow(() -> new ApiException("Agreement not found", HttpStatus.NOT_FOUND));
        companyAccess.requireTenantOrNotFound(agreement.getCompanyId(), "Agreement not found");
        if ("COMPANY".equals(agreement.getKind())) {
            throw new ApiException("This is the company's own standing agreement. The system keeps it: it follows the "
                    + "company's fee terms and covers every router no investor holds.", HttpStatus.CONFLICT);
        }
        return agreement;
    }

    private Investor requireActiveInvestor(UUID investorId) {
        // a SYSADMIN may name any registered investor (linking it to the selected company is
        // what this call may be doing); a company admin only one already linked to it
        Investor investor = (SecurityUtils.isPlatformAdmin()
                ? companyWork.callUnder(null, "investors:lookup", () -> investorRepository.findById(investorId))
                : investorRepository.findById(investorId))
                .orElseThrow(() -> new ApiException("Investor not found", HttpStatus.NOT_FOUND));
        if (!Investor.ACTIVE.equals(investor.getStatus())) {
            throw new ApiException("Investor " + investor.getCode() + " is retired.", HttpStatus.CONFLICT);
        }
        if ("COMPANY".equals(investor.getKind())) {
            throw new ApiException("This record stands for the company itself, not an investor. The system keeps it.",
                    HttpStatus.CONFLICT);
        }
        return investor;
    }

    private Investor requireVisibleInvestor(UUID investorId, UUID tenant) {
        Investor investor = investorRepository.findById(investorId)
                .orElseThrow(() -> new ApiException("Investor not found", HttpStatus.NOT_FOUND));
        if (tenant != null) {
            Integer linked = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM company_investors WHERE tenant_id = ? AND investor_id = ?",
                    Integer.class, tenant, investorId);
            if (linked == null || linked == 0) {
                throw new ApiException("Investor not found", HttpStatus.NOT_FOUND);
            }
        }
        return investor;
    }

    private void requirePlatformAdmin() {
        if (!SecurityUtils.isPlatformAdmin()) {
            throw new ApiException("Only a system administrator may do this.", HttpStatus.FORBIDDEN);
        }
    }

    /**
     * The one company whose investor records the caller sees: a company admin's own company,
     * the company a SYSADMIN has selected, or none (a SYSADMIN looking at all companies).
     */
    private UUID visibleTenantOrNull() {
        UserPrincipal caller = SecurityUtils.getCurrentUser();
        if (caller == null) {
            throw new ApiException("Not authenticated.", HttpStatus.UNAUTHORIZED);
        }
        if (SecurityUtils.isPlatformAdmin(caller)) {
            String selected = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
            return selected == null || selected.isBlank() ? null : tenantRegistry.getId(selected);
        }
        return tenantRegistry.getId(companyAssignment.resolveForNewRecord(null));
    }

    private void ensureLinked(UUID investorId, UUID tenant) {
        jdbcTemplate.update("""
                INSERT INTO company_investors (tenant_id, investor_id, created_by) VALUES (?, ?, ?)
                ON CONFLICT (tenant_id, investor_id) DO UPDATE SET status = 'ACTIVE'
                """, tenant, investorId, SecurityUtils.getCurrentUsername());
    }

    /**
     * An agreement made without rules of its own takes the company's standing terms: a
     * percentage of hotspot income and an amount per PPPoE customer who paid in the month.
     */
    private void saveStandardRules(UUID agreementId, UUID tenant) {
        java.math.BigDecimal[] terms = jdbcTemplate.query(
                "SELECT hotspot_fee_percent, pppoe_fee_per_customer FROM tenant_settings WHERE tenant_id = ?",
                rs -> rs.next() ? new java.math.BigDecimal[]{rs.getBigDecimal(1), rs.getBigDecimal(2)}
                        : new java.math.BigDecimal[]{new java.math.BigDecimal("3"), new java.math.BigDecimal("25")}, tenant);
        ruleRepository.saveAllAndFlush(List.of(
                RevenueShareRule.builder().agreementId(agreementId)
                        .serviceType(com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType.HOTSPOT)
                        .calculationBasis(com.ikonex.ibs_api.domain.investor.entity.CalculationBasis.PERCENTAGE_OF_GROSS)
                        .rateValue(terms[0]).build(),
                RevenueShareRule.builder().agreementId(agreementId)
                        .serviceType(com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType.PPPOE)
                        .calculationBasis(com.ikonex.ibs_api.domain.investor.entity.CalculationBasis.FIXED_PER_ACTIVE_SUBSCRIBER)
                        .rateValue(terms[1]).build()));
    }

    private void saveRules(UUID agreementId, List<RuleRequest> rules) {
        if (rules == null || rules.isEmpty()) {
            return;
        }
        for (RuleRequest rule : rules) {
            // a rule is written for hotspot or for PPPoE: the month-end charge is worked out per service
            if (rule.serviceType() == com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType.ALL) {
                throw new ApiException("Write one rule for HOTSPOT and one for PPPOE.", HttpStatus.BAD_REQUEST);
            }
            if (rule.calculationBasis() == com.ikonex.ibs_api.domain.investor.entity.CalculationBasis.PERCENTAGE_OF_GROSS
                    && rule.rateValue().compareTo(new java.math.BigDecimal("100")) > 0) {
                throw new ApiException("A percentage cannot be more than 100.", HttpStatus.BAD_REQUEST);
            }
        }
        ruleRepository.saveAllAndFlush(rules.stream().map(r -> RevenueShareRule.builder()
                .agreementId(agreementId).serviceType(r.serviceType()).calculationBasis(r.calculationBasis())
                .rateValue(r.rateValue()).build()).toList());
    }

    private void audit(String subModule, String action, String description) {
        auditLogService.log(SecurityUtils.getCurrentUsername(), AUDIT_MODULE, subModule, action, description,
                "INVESTOR", true);
    }

    private Map<UUID, List<CompanyLink>> companyLinks(UUID tenant, UUID investorId) {
        StringBuilder sql = new StringBuilder("""
                SELECT ci.investor_id, c.code, c.name, ci.status, ci.since
                  FROM company_investors ci JOIN companies c ON c.id = ci.tenant_id WHERE 1 = 1
                """);
        List<Object> args = new ArrayList<>();
        if (tenant != null) {
            sql.append(" AND ci.tenant_id = ?");
            args.add(tenant);
        }
        if (investorId != null) {
            sql.append(" AND ci.investor_id = ?");
            args.add(investorId);
        }
        sql.append(" ORDER BY c.name");
        Map<UUID, List<CompanyLink>> result = new LinkedHashMap<>();
        jdbcTemplate.query(sql.toString(), rs -> {
            Date since = rs.getDate("since");
            result.computeIfAbsent(rs.getObject("investor_id", UUID.class), k -> new ArrayList<>())
                    .add(new CompanyLink(rs.getString("code"), rs.getString("name"), rs.getString("status"),
                            since == null ? null : since.toLocalDate()));
        }, args.toArray());
        return result;
    }

    private List<AgreementView> agreements(UUID investorId, UUID tenant) {
        List<InvestorAgreement> list = agreementRepository.findByInvestorIdOrderByCreatedAtDesc(investorId).stream()
                .filter(a -> tenant == null || tenant.equals(a.getCompanyId()))
                .toList();
        return list.stream().map(this::agreementView).toList();
    }

    private AgreementView agreementView(InvestorAgreement a) {
        List<RuleView> rules = ruleRepository.findByAgreementIdAndIsActiveTrue(a.getId()).stream()
                .map(r -> new RuleView(r.getId(), r.getServiceType().name(), r.getCalculationBasis().name(),
                        r.getRateValue(), r.getCurrency()))
                .toList();
        String code = tenantRegistry.getCode(a.getCompanyId());
        String name = jdbcTemplate.query("SELECT name FROM companies WHERE id = ?",
                rs -> rs.next() ? rs.getString(1) : null, a.getCompanyId());
        return new AgreementView(a.getId(), a.getAgreementCode(), code, name, a.getInvestorId(), a.getName(),
                a.getEffectiveStartDate(), a.getEffectiveEndDate(), a.getStatus().name(), rules);
    }

    private List<AssignmentView> assignments(UUID investorId, Long routerId, UUID tenant, boolean currentOnly) {
        StringBuilder sql = new StringBuilder("""
                SELECT o.id, o.router_id, nd.name AS router_name, s.name AS station_name, c.code AS company_code,
                       c.name AS company_name, o.investor_id, i.code AS investor_code, i.legal_name,
                       o.agreement_id, a.agreement_code, o.start_date, o.end_date, o.notes
                  FROM router_ownership_history o
                  JOIN investors i ON i.id = o.investor_id
                  JOIN investor_agreements a ON a.id = o.agreement_id
                  JOIN companies c ON c.id = o.tenant_id
                  LEFT JOIN network_device nd ON nd.id = o.router_id
                  LEFT JOIN stations s ON s.idxno::text = nd.station_id AND s.tenant_id = o.tenant_id
                 WHERE 1 = 1
                """);
        List<Object> args = new ArrayList<>();
        if (investorId != null) {
            sql.append(" AND o.investor_id = ?");
            args.add(investorId);
        }
        if (routerId != null) {
            sql.append(" AND o.router_id = ?");
            args.add(routerId);
        }
        if (tenant != null) {
            sql.append(" AND o.tenant_id = ?");
            args.add(tenant);
        }
        if (currentOnly) {
            sql.append(" AND o.end_date IS NULL");
        }
        sql.append(" ORDER BY o.end_date NULLS FIRST, o.start_date DESC");
        return jdbcTemplate.query(sql.toString(), (rs, n) -> {
            Timestamp end = rs.getTimestamp("end_date");
            return new AssignmentView(rs.getObject("id", UUID.class), rs.getLong("router_id"),
                    rs.getString("router_name"), rs.getString("station_name"), rs.getString("company_code"),
                    rs.getString("company_name"), rs.getObject("investor_id", UUID.class),
                    rs.getString("investor_code"), rs.getString("legal_name"),
                    rs.getObject("agreement_id", UUID.class), rs.getString("agreement_code"),
                    rs.getTimestamp("start_date").toLocalDateTime(), end == null ? null : end.toLocalDateTime(),
                    rs.getString("notes"));
        }, args.toArray());
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * The company an administrator's view of this investor is narrowed to: a company admin's
     * own, or the company a SYSADMIN has selected; null for a SYSADMIN looking at all companies.
     * An investor the caller may not see is "not found".
     */
    @Transactional(readOnly = true)
    public UUID portfolioScope(UUID investorId) {
        UUID tenant = visibleTenantOrNull();
        requireVisibleInvestor(investorId, tenant);
        return tenant;
    }

    /** Used by the account form: an account may only be linked to a registered, active investor. */
    @Transactional(readOnly = true)
    public boolean isActiveInvestor(UUID investorId) {
        return investorId != null && investorRepository.existsByIdAndStatus(investorId, Investor.ACTIVE);
    }
}
