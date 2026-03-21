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

    // ── Fetch ──────────────────────────────────────────────────────────────

    public List<AuditLogDTO> getAllAuditLogs() {
        return auditLogRepository.findAll()
                .stream()
                .map(this::toDTO)
                .collect(Collectors.toList());
    }

  
    public void log(String bearerToken,
                    String module,
                    String subModule,
                    String action,
                    String actionDescription,
                    String accessTo) {

        String username = jwtUtil.extractUsername(bearerToken);

        AuditLog entry = new AuditLog();
        entry.setUsername(username);
        entry.setModule(module);
        entry.setSubModule(subModule);
        entry.setAction(action);
        entry.setActionDescription(actionDescription);
        entry.setAccessTo(accessTo);
        entry.setAccessTime(LocalDateTime.now());

        auditLogRepository.save(entry);
    }

  
    public void log(String username,
                    String module,
                    String subModule,
                    String action,
                    String actionDescription,
                    String accessTo,
                    boolean usernameAlreadyResolved) {

        AuditLog entry = new AuditLog();
        entry.setUsername(username != null ? username : "unknown");
        entry.setModule(module);
        entry.setSubModule(subModule);
        entry.setAction(action);
        entry.setActionDescription(actionDescription);
        entry.setAccessTo(accessTo);
        entry.setAccessTime(LocalDateTime.now());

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
                log.getAccessTo()
        );
    }
}