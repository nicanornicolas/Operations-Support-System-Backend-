package com.ikonex.ibs_api.networkdevice.dto;

import java.time.LocalDateTime;

public class DeviceResponse {

    private Long id;
    private String name;
    private String ipAddress;
    private Integer port;
    private String location;
    private Boolean active;
    private LocalDateTime createdAt;

    public DeviceResponse() {}

    public DeviceResponse(Long id, String name, String ipAddress, Integer port,
                          String location, Boolean active, LocalDateTime createdAt) {
        this.id = id;
        this.name = name;
        this.ipAddress = ipAddress;
        this.port = port;
        this.location = location;
        this.active = active;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }

    public Integer getPort() { return port; }
    public void setPort(Integer port) { this.port = port; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public Boolean getActive() { return active; }
    public void setActive(Boolean active) { this.active = active; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}