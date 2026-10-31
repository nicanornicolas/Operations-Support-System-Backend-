package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.systemsetup.dto.AuditLogDTO;
import com.ikonex.ibs_api.systemsetup.entity.AuditLog;
import com.ikonex.ibs_api.systemsetup.entity.PlatformAuditLog;
import com.ikonex.ibs_api.systemsetup.repository.PlatformAuditLogRepository;
import com.ikonex.ibs_api.systemsetup.repository.AuditLogRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
@lombok.extern.slf4j.Slf4j
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;
    private final PlatformAuditLogRepository platformAuditLogRepository;
    private final JwtUtil jwtUtil;
    private final org.springframework.beans.factory.ObjectProvider<com.ikonex.ibs_api.platform.tenancy.CompanyWork> companyWork;

    public AuditLogService(AuditLogRepository auditLogRepository,
                           PlatformAuditLogRepository platformAuditLogRepository,
                           JwtUtil jwtUtil,
                           org.springframework.beans.factory.ObjectProvider<com.ikonex.ibs_api.platform.tenancy.CompanyWork> companyWork) {
        this.auditLogRepository = auditLogRepository;
        this.platformAuditLogRepository = platformAuditLogRepository;
        this.jwtUtil = jwtUtil;
        this.companyWork = companyWork;
    }

    /** Platform events (no company). SYSADMIN only. */
    public List<AuditLogDTO> getPlatformAuditLogs() {
        if (!com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin()) {
            throw new com.ikonex.ibs_api.common.exception.ApiException(
                    "Only a system administrator can view the platform audit log.",
                    org.springframework.http.HttpStatus.FORBIDDEN);
        }
        return platformAuditLogRepository.findAll().stream()
                .map(entry -> new AuditLogDTO(entry.getIdxno(), entry.getUsername(), entry.getModule(),
                        entry.getSubModule(), entry.getActionDescription(), entry.getAction(),
                        entry.getAccessTime(), entry.getAccessTo(), entry.getStationId(), null))
                .collect(Collectors.toList());
    }

    /** An event that belongs to no company, e.g. a SYSADMIN switching company. */
    public void logPlatform(String username, String module, String subModule, String action,
                            String actionDescription, String accessTo) {
        save(username, module, subModule, action, actionDescription, accessTo, null, null, true);
    }

    /**
     * Company events go to audit_log, filed under the caller's company or, for a SYSADMIN
     * working inside a company, the selected one. Events with no company go to
     * platform_audit_log, so audit_log never holds a company-less row.
     */
    private void save(String username, String module, String subModule, String action,
                      String actionDescription, String accessTo, String stationId, String companyId,
                      boolean platformEvent) {
        String company = platformEvent ? null
                : companyId != null && !companyId.isBlank()
                ? companyId
                : com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
        LocalDateTime now = LocalDateTime.now();
        if (company == null || company.isBlank()) {
            PlatformAuditLog entry = new PlatformAuditLog();
            entry.setUsername(username != null ? username : "unknown");
            entry.setModule(module);
            entry.setSubModule(subModule);
            entry.setAction(action);
            entry.setActionDescription(actionDescription);
            entry.setAccessTo(accessTo);
            entry.setAccessTime(now);
            entry.setStationId(stationId);
            // like a company line: an audit line that cannot be written never fails the action
            // it records (a sign-in, for one)
            try {
                platformAuditLogRepository.save(entry);
            } catch (RuntimeException e) {
                log.error("AUDIT_WRITE_FAILED platform module={} action={}: {}", module, action, e.getMessage());
            }
            return;
        }
        AuditLog entry = new AuditLog();
        entry.setUsername(username != null ? username : "unknown");
        entry.setModule(module);
        entry.setSubModule(subModule);
        entry.setAction(action);
        entry.setActionDescription(actionDescription);
        entry.setAccessTo(accessTo);
        entry.setAccessTime(now);
        entry.setStationId(stationId);
        entry.setCompanyId(company);
        // The row belongs to its company, which is not always the company the work is bound
        // to (a SYSADMIN on "all companies" acting on one company's record). Under row
        // security it is written under its own company; and an audit line that cannot be
        // written is logged, never allowed to fail the action it records.
        java.util.UUID tenant = com.ikonex.ibs_api.platform.tenancy.TenantRegistry.lookupId(company);
        com.ikonex.ibs_api.platform.tenancy.CompanyWork work = companyWork.getIfAvailable();
        try {
            if (tenant == null || work == null) {
                auditLogRepository.save(entry);
            } else {
                work.runUnder(tenant, "audit", () -> auditLogRepository.save(entry));
            }
        } catch (RuntimeException e) {
            log.error("AUDIT_WRITE_FAILED company={} module={} action={}: {}", company, module, action, e.getMessage());
        }
    }

   
    public List<AuditLogDTO> getAllAuditLogs() {
        // Platform admin: all logs or the selected company's; company admin: the company's;
        // station staff: the station's; no company: nothing (fail closed).
        com.ikonex.ibs_api.security.SecurityUtils.DataScope scope =
                com.ikonex.ibs_api.security.SecurityUtils.currentDataScope();
        List<AuditLog> logs = switch (scope.level()) {
            case ALL -> auditLogRepository.findAll();
            case COMPANY -> auditLogRepository.findByCompanyId(scope.companyId());
            case STATION -> auditLogRepository.findByStationIdAndCompanyId(scope.stationId(), scope.companyId());
            case NONE -> List.of();
        };
        return logs.stream()
                .map(this::toDTO)
                .collect(Collectors.toList());
    }

  
    public void log(String bearerToken,
                    String module,
                    String subModule,
                    String action,
                    String actionDescription,
                    String accessTo) {

        String username = null;
        String stationId = null;
        String companyId = null;

        if (bearerToken != null && bearerToken.startsWith("Bearer ")) {
            String token = bearerToken.substring(7);
            if (jwtUtil.isTokenValid(token)) {
                username = jwtUtil.extractUsername(token);
                stationId = jwtUtil.extractStationId(token);
                companyId = jwtUtil.extractCompanyId(token);
            }
        }

        if (username == null) {
            com.ikonex.ibs_api.security.jwt.UserPrincipal currentUser = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
            if (currentUser != null) {
                username = currentUser.getUsername();
                stationId = currentUser.getStationId();
                companyId = currentUser.getCompanyId();
            } else {
                username = "unknown";
            }
        }

        save(username, module, subModule, action, actionDescription, accessTo, stationId, companyId, false);
    }

  
    public void log(String username,
                    String module,
                    String subModule,
                    String action,
                    String actionDescription,
                    String accessTo,
                    boolean usernameAlreadyResolved) {

        String stationId = null;
        String companyId = null;
        com.ikonex.ibs_api.security.jwt.UserPrincipal currentUser = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (currentUser != null) {
            stationId = currentUser.getStationId();
            companyId = currentUser.getCompanyId();
        }

        save(username, module, subModule, action, actionDescription, accessTo, stationId, companyId, false);
    }


    private AuditLogDTO toDTO(AuditLog log) {
        return new AuditLogDTO(
                log.getIdxno(),
                log.getUsername(),
                log.getModule(),
                log.getSubModule(),
                log.getActionDescription(),
                log.getAction(),
                log.getAccessTime(),
                log.getAccessTo(),
                log.getStationId(),
                log.getCompanyId()
        );
    }
}