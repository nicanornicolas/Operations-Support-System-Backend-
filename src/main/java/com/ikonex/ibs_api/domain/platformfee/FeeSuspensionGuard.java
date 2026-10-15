package com.ikonex.ibs_api.domain.platformfee;

import com.ikonex.ibs_api.common.exception.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Stops NEW sales when system fees are unpaid past the suspension day: new hotspot
 * purchases and PPPoE renewals on the routers of the investor who is behind, or on every
 * router of a company that is suspended as a whole. Time a customer has already paid for
 * is never touched.
 * <p>
 * Off until {@code platform.fees.suspension-enforced=true}: the standing is still worked
 * out and shown, nothing is blocked. A fault in this check never blocks a sale.
 * </p>
 */
@Slf4j
@Component
public class FeeSuspensionGuard {

    public static final String MESSAGE =
            "New purchases are paused on this network. Please contact your internet provider.";

    public static final String STAFF_MESSAGE = "Sales on this router are suspended because the system fee is unpaid. "
            + "They resume as soon as it is paid: the company admin pays under Finance > Expenses, an investor "
            + "in the investor portal.";

    private final JdbcTemplate jdbc;
    private final boolean enforced;

    public FeeSuspensionGuard(JdbcTemplate jdbc,
                              @Value("${platform.fees.suspension-enforced:false}") boolean enforced) {
        this.jdbc = jdbc;
        this.enforced = enforced;
        log.info("[PlatformFees] platform.fees.suspension-enforced={}", enforced);
    }

    /**
     * @param routerId    network_device.id the sale is made on, when known
     * @param companyCode the company the sale belongs to
     */
    public void requireSalesAllowed(Long routerId, String companyCode) {
        if (blockedBy(routerId, companyCode) != null) {
            throw new ApiException(MESSAGE, HttpStatus.FORBIDDEN);
        }
    }

    /**
     * The same rule for what staff do in place of a customer's purchase: minting vouchers and
     * recording a cash or bank payment that renews a subscription. Without it a suspended
     * company would simply sell by hand. Answers staff, so it says why.
     */
    public void requireStaffSaleAllowed(Long routerId, String companyCode) {
        if (blockedBy(routerId, companyCode) != null) {
            throw new ApiException(STAFF_MESSAGE, HttpStatus.FORBIDDEN);
        }
    }

    /** What is suspended, or null when the sale may go ahead (always null while not enforced). */
    private String blockedBy(Long routerId, String companyCode) {
        if (!enforced) {
            return null;
        }
        String blockedBy = null;
        try {
            if (companyCode != null && !companyCode.isBlank()) {
                Integer company = jdbc.queryForObject("SELECT count(*) FROM tenant_settings ts JOIN companies c "
                        + "ON c.id = ts.tenant_id WHERE lower(btrim(c.code)) = lower(btrim(?)) "
                        + "AND ts.status = 'SUSPENDED' AND ts.suspended_reason = ?", Integer.class,
                        companyCode, PlatformFeeService.REASON_FEES);
                if (company != null && company > 0) {
                    blockedBy = "company " + companyCode;
                }
            }
            if (blockedBy == null && routerId != null) {
                Integer router = jdbc.queryForObject("SELECT count(*) FROM router_ownership_history roh "
                        + "JOIN investor_agreements a ON a.id = roh.agreement_id "
                        + "WHERE roh.router_id = ? AND roh.start_date <= now() "
                        + "AND (roh.end_date IS NULL OR roh.end_date > now()) AND a.fee_status = 'SUSPENDED'",
                        Integer.class, routerId);
                if (router != null && router > 0) {
                    blockedBy = "router " + routerId;
                }
            }
            // a router no investor holds is the company's own: its standing agreement decides
            if (blockedBy == null && companyCode != null && !companyCode.isBlank()) {
                Integer own = jdbc.queryForObject("SELECT count(*) FROM investor_agreements a JOIN companies c "
                        + "ON c.id = a.tenant_id WHERE lower(btrim(c.code)) = lower(btrim(?)) AND a.kind = 'COMPANY' "
                        + "AND a.status = 'ACTIVE' AND a.fee_status = 'SUSPENDED' "
                        + "AND (CAST(? AS bigint) IS NULL OR NOT EXISTS (SELECT 1 FROM router_ownership_history roh "
                        + "WHERE roh.router_id = CAST(? AS bigint) AND roh.start_date <= now() "
                        + "AND (roh.end_date IS NULL OR roh.end_date > now())))", Integer.class,
                        companyCode, routerId, routerId);
                if (own != null && own > 0) {
                    blockedBy = "the own routers of company " + companyCode;
                }
            }
        } catch (DataAccessException ex) {
            log.error("PLATFORM_FEES suspension check failed, sale allowed: {}", ex.getMessage());
            return null;
        }
        if (blockedBy != null) {
            log.warn("PLATFORM_FEES sale refused: {} is suspended for unpaid system fees", blockedBy);
        }
        return blockedBy;
    }
}
