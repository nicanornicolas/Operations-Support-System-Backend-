package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.systemsetup.dto.AuditLogDTO;
import com.ikonex.ibs_api.systemsetup.entity.AuditLog;
import com.ikonex.ibs_api.systemsetup.repository.AuditLogRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;
    private final JwtUtil jwtUtil;

    public AuditLogService(AuditLogRepository auditLogRepository, JwtUtil jwtUtil) {
        this.auditLogRepository = auditLogRepository;
        this.jwtUtil = jwtUtil;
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

        AuditLog entry = new AuditLog();
        entry.setUsername(username);
        entry.setModule(module);
        entry.setSubModule(subModule);
        entry.setAction(action);
        entry.setActionDescription(actionDescription);
        entry.setAccessTo(accessTo);
        entry.setAccessTime(LocalDateTime.now());
        entry.setStationId(stationId);
        entry.setCompanyId(companyId);

        auditLogRepository.save(entry);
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

        AuditLog entry = new AuditLog();
        entry.setUsername(username != null ? username : "unknown");
        entry.setModule(module);
        entry.setSubModule(subModule);
        entry.setAction(action);
        entry.setActionDescription(actionDescription);
        entry.setAccessTo(accessTo);
        entry.setAccessTime(LocalDateTime.now());
        entry.setStationId(stationId);
        entry.setCompanyId(companyId);

        auditLogRepository.save(entry);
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