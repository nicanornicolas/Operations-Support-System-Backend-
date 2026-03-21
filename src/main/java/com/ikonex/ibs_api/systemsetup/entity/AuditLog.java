package com.ikonex.ibs_api.systemsetup.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "audit_log")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    @Column(nullable = false, length = 100)
    private String username;

    @Column(length = 100)
    private String module;

    @Column(name = "sub_module", length = 100)
    private String subModule;

    @Column(name = "action_description", columnDefinition = "TEXT")
    private String actionDescription;

    @Column(length = 10)
    private String action;

    @Column(name = "access_time")
    private LocalDateTime accessTime;

    @Column(name = "access_to", length = 255)
    private String accessTo;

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
}