package com.ikonex.ibs_api.domain.company.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.platformfee.PlatformEntity;
import com.ikonex.ibs_api.network.infrastructure.service.EdgeRouterRemovalService;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * Removes a company (owner, 2026-11-11; system administrators only).
 * <ul>
 *   <li><b>Deleted</b> when nothing refers to it. Since the tenancy work every company record
 *       (customers, payments, routers, packages, users, settings) carries the company's tenant id
 *       with a foreign key, so the database refuses the delete while any record remains.</li>
 *   <li><b>Retired</b> otherwise: switched off (inactive companies are left out of every company
 *       list), its accounts no longer sign in (AuthService), and each of its routers goes through
 *       the router rule (history: retired; none: deleted). Every record is kept for the books.</li>
 * </ul>
 * The platform's own entity can never be removed.
 */
@Slf4j
@Service
public class CompanyRemovalService {

    private final CompanyRepository companyRepository;
    private final NetworkDeviceRepository deviceRepository;
    private final NetworkDeviceService deviceService;
    private final NetworkRouterRepository routerRepository;
    private final EdgeRouterRemovalService edgeRouterRemovalService;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate newTransaction;

    public CompanyRemovalService(CompanyRepository companyRepository, NetworkDeviceRepository deviceRepository,
                                 NetworkDeviceService deviceService, NetworkRouterRepository routerRepository,
                                 EdgeRouterRemovalService edgeRouterRemovalService, JdbcTemplate jdbcTemplate,
                                 PlatformTransactionManager transactionManager) {
        this.companyRepository = companyRepository;
        this.deviceRepository = deviceRepository;
        this.deviceService = deviceService;
        this.routerRepository = routerRepository;
        this.edgeRouterRemovalService = edgeRouterRemovalService;
        this.jdbcTemplate = jdbcTemplate;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * @param routersKept routers that could not be retired, with the reason (for example PPPoE
     *                    accounts still homed on them); empty when all went
     */
    public record Outcome(String code, String name, boolean deleted, int routersRetired, List<String> routersKept) {
    }

    public Outcome remove(String code) {
        Company company = companyRepository.findByCode(code == null ? "" : code.trim())
                .orElseThrow(() -> new ApiException("Company not found: " + code, HttpStatus.NOT_FOUND));
        String entityType = jdbcTemplate.query("SELECT entity_type FROM companies WHERE id = ?",
                (rs, i) -> rs.getString(1), company.getId()).stream().findFirst().orElse(null);
        if (PlatformEntity.TYPE.equals(entityType)) {
            throw new ApiException("The platform's own entity cannot be removed.", HttpStatus.CONFLICT);
        }

        if (tryDelete(company)) {
            log.info("[COMPANY] deleted company {} ({}): nothing referred to it", company.getCode(), company.getName());
            return new Outcome(company.getCode(), company.getName(), true, 0, List.of());
        }
        return retire(company.getCode());
    }

    /** Deletes the company in its own transaction; false when any record still refers to it. */
    private boolean tryDelete(Company company) {
        try {
            return Boolean.TRUE.equals(newTransaction.execute(status -> {
                // part of the company record itself: its payment accounts, and the settings row a
                // trigger adds to every new company (trg_companies_default_settings)
                jdbcTemplate.update("DELETE FROM payment_accounts WHERE company_id = ?", company.getId());
                jdbcTemplate.update("DELETE FROM tenant_settings WHERE tenant_id = ?", company.getId());
                int deleted = jdbcTemplate.update("DELETE FROM companies WHERE id = ?", company.getId());
                return deleted == 1;
            }));
        } catch (DataIntegrityViolationException ex) {
            log.info("[COMPANY] {} has records, so it is retired, not deleted: {}", company.getCode(),
                    ex.getMostSpecificCause().getMessage());
            return false;
        }
    }

    private Outcome retire(String code) {
        Outcome outcome = newTransaction.execute(status -> {
            Company company = companyRepository.findByCode(code)
                    .orElseThrow(() -> new ApiException("Company not found: " + code, HttpStatus.NOT_FOUND));
            company.setIsActive(false);
            companyRepository.saveAndFlush(company);
            return new Outcome(company.getCode(), company.getName(), false, 0, List.of());
        });

        int retired = 0;
        List<String> kept = new ArrayList<>();
        for (NetworkDevice device : deviceRepository.findByCompanyIdIgnoreCase(code)) {
            if (Boolean.FALSE.equals(device.getActive())) continue;
            try {
                newTransaction.executeWithoutResult(status -> deviceService.deleteDevice(device.getId()));
                retired++;
            } catch (ApiException ex) {
                kept.add(device.getName() + ": " + ex.getMessage());
            }
        }
        for (NetworkRouter router : routerRepository.findByCompanyId(code)) {
            if ("RETIRED".equals(router.getNodeStatus())) continue;
            try {
                newTransaction.executeWithoutResult(status -> edgeRouterRemovalService.remove(router));
                retired++;
            } catch (ApiException ex) {
                kept.add(router.getName() + ": " + ex.getMessage());
            }
        }
        log.info("[COMPANY] retired company {}: {} router record(s) retired or deleted, {} kept", code, retired, kept.size());
        return new Outcome(outcome.code(), outcome.name(), false, retired, kept);
    }
}
