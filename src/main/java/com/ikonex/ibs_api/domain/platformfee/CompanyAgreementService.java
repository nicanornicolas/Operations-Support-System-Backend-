package com.ikonex.ibs_api.domain.platformfee;

import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * The standing company agreement (owner decision 2026-10-12): every internet provider on the
 * platform has one agreement of its own, with the company itself as the payer. It carries
 * the company's fee terms and covers everything that is not held under an investor
 * agreement, so no income is outside the system fee. When a router is given to an investor,
 * that investor's agreement takes it over from the day it starts.
 * <p>
 * The payer is a record in the investor register of kind COMPANY that stands for the company.
 * It is created here, never through the investor screens, and those screens do not list it.
 * </p>
 * Safe to run at any time: a company that has its agreement is left alone.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CompanyAgreementService {

    public static final String KIND_COMPANY = "COMPANY";
    static final String AGREEMENT_NAME = "Company's own routers";

    private static final String ACTOR = "company-agreement";
    private static final ZoneId EAT = ZoneId.of("Africa/Nairobi");

    private final JdbcTemplate jdbc;
    private final CompanyWork companyWork;

    private record Company(UUID id, String code, String name) { }

    /** Never fails the job that calls it: a company left without its agreement is tried again next time. */
    public int ensureAllQuietly() {
        try {
            return ensureAll();
        } catch (RuntimeException ex) {
            log.error("COMPANY_AGREEMENT could not be checked: {}", ex.getMessage(), ex);
            return 0;
        }
    }

    /** @return how many agreements were created this time */
    public int ensureAll() {
        // platform scope reads every company; each company's records are then written under it
        List<Company> missing = companyWork.callUnder(null, ACTOR, () -> jdbc.query("""
                SELECT c.id, c.code, c.name
                  FROM companies c
                 WHERE c.is_active AND c.entity_type = 'ISP_TENANT'
                   AND NOT EXISTS (SELECT 1 FROM investor_agreements a
                                    WHERE a.tenant_id = c.id AND a.kind = 'COMPANY' AND a.status = 'ACTIVE')
                 ORDER BY c.code
                """, (rs, n) -> new Company(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3))));
        int created = 0;
        for (Company company : missing) {
            try {
                UUID payer = companyWork.callUnder(null, ACTOR, () -> ownAccount(company));
                companyWork.runUnder(company.id(), ACTOR, () -> createAgreement(company, payer));
                created++;
                log.info("COMPANY_AGREEMENT standing agreement created for {}", company.code());
            } catch (RuntimeException ex) {
                log.error("COMPANY_AGREEMENT could not be created for {}: {}", company.code(), ex.getMessage(), ex);
            }
        }
        return created;
    }

    /** The register record that stands for the company; the register is written in platform scope. */
    private UUID ownAccount(Company company) {
        jdbc.update("""
                INSERT INTO investors (legal_name, kind, own_company_id, notes, created_by)
                VALUES (?, 'COMPANY', ?, 'The company itself: pays the system fee for routers held by no investor.', 'system')
                ON CONFLICT (own_company_id) WHERE own_company_id IS NOT NULL DO NOTHING
                """, company.name(), company.id());
        return jdbc.queryForObject("SELECT id FROM investors WHERE own_company_id = ?", UUID.class, company.id());
    }

    private void createAgreement(Company company, UUID payer) {
        jdbc.update("""
                INSERT INTO company_investors (tenant_id, investor_id, created_by)
                SELECT ?, ?, 'system'
                 WHERE NOT EXISTS (SELECT 1 FROM company_investors WHERE tenant_id = ? AND investor_id = ?)
                """, company.id(), payer, company.id(), payer);
        Object[] terms = jdbc.query("""
                SELECT hotspot_fee_percent, pppoe_fee_per_customer, platform_fee_effective_from
                  FROM tenant_settings WHERE tenant_id = ?
                """, rs -> rs.next()
                ? new Object[]{rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getObject(3, LocalDate.class)}
                : new Object[]{new BigDecimal("3"), new BigDecimal("25"), null}, company.id());
        // charged from the month it is made in, unless the company has its own start date
        LocalDate start = terms[2] != null ? (LocalDate) terms[2] : LocalDate.now(EAT).withDayOfMonth(1);
        Long number = jdbc.queryForObject("SELECT nextval('investor_agreement_code_seq')", Long.class);
        UUID agreementId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO investor_agreements (id, agreement_code, company_id, tenant_id, investor_id, name,
                                                 effective_start_date, status, kind)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE', 'COMPANY')
                """, agreementId, "AGR-%06d".formatted(number), company.id(), company.id(), payer, AGREEMENT_NAME, start);
        jdbc.update("""
                INSERT INTO revenue_share_rules (agreement_id, tenant_id, service_type, calculation_basis, rate_value)
                VALUES (?, ?, 'HOTSPOT', 'PERCENTAGE_OF_GROSS', ?), (?, ?, 'PPPOE', 'FIXED_PER_ACTIVE_SUBSCRIBER', ?)
                """, agreementId, company.id(), terms[0], agreementId, company.id(), terms[1]);
    }

    /**
     * A company's fee terms changed: its standing agreement follows them. Investor agreements
     * keep the rules they were made with.
     */
    public void applyTerms(UUID tenantId, BigDecimal hotspotPercent, BigDecimal pppoePerCustomer) {
        companyWork.runUnder(tenantId, ACTOR, () -> {
            jdbc.update("""
                    UPDATE revenue_share_rules r SET rate_value = ?
                      FROM investor_agreements a
                     WHERE a.id = r.agreement_id AND a.tenant_id = ? AND a.kind = 'COMPANY' AND a.status = 'ACTIVE'
                       AND r.tenant_id = ? AND r.service_type = 'HOTSPOT' AND r.is_active
                    """, hotspotPercent, tenantId, tenantId);
            jdbc.update("""
                    UPDATE revenue_share_rules r SET rate_value = ?
                      FROM investor_agreements a
                     WHERE a.id = r.agreement_id AND a.tenant_id = ? AND a.kind = 'COMPANY' AND a.status = 'ACTIVE'
                       AND r.tenant_id = ? AND r.service_type = 'PPPOE' AND r.is_active
                    """, pppoePerCustomer, tenantId, tenantId);
        });
    }
}
