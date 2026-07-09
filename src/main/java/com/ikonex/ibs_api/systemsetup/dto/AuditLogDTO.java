package com.ikonex.ibs_api.systemsetup.dto;

import java.time.LocalDateTime;

public class AuditLogDTO {

    private Long idxno;
    private String username;
    private String module;
    private String subModule;
    private String actionDescription;
    private String action;
    private LocalDateTime accessTime;
    private String accessTo;
    private String stationId;
    private String companyId;

    public AuditLogDTO() {}

    public AuditLogDTO(Long idxno, String username, String module, String subModule,
                       String actionDescription, String action,
                       LocalDateTime accessTime, String accessTo) {
        this(idxno, username, module, subModule, actionDescription, action, accessTime, accessTo, null, null);
    }

    public AuditLogDTO(Long idxno, String username, String module, String subModule,
                       String actionDescription, String action,
                       LocalDateTime accessTime, String accessTo,
                       String stationId, String companyId) {
        this.idxno = idxno;
        this.username = username;
        this.module = module;
        this.subModule = subModule;
        this.actionDescription = actionDescription;
        this.action = action;
        this.accessTime = accessTime;
        this.accessTo = accessTo;
        this.stationId = stationId;
        this.companyId = companyId;
    }


    public Long getIdxno() { return idxno; }
    public void setIdxno(Long idxno) { this.idxno = idxno; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getModule() { return module; }
    public void setModule(String module) { this.module = module; }

    public String getSubModule() { return subModule; }
    public void setSubModule(String subModule) { this.subModule = subModule; }

    public String getActionDescription() { return actionDescription; }
    public void setActionDescription(String actionDescription) { this.actionDescription = actionDescription; }

    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }

    public LocalDateTime getAccessTime() { return accessTime; }
    public void setAccessTime(LocalDateTime accessTime) { this.accessTime = accessTime; }

    public String getAccessTo() { return accessTo; }
    public void setAccessTo(String accessTo) { this.accessTo = accessTo; }

    public String getStationId() { return stationId; }
    public void setStationId(String stationId) { this.stationId = stationId; }

    public String getCompanyId() { return companyId; }
    public void setCompanyId(String companyId) { this.companyId = companyId; }
}