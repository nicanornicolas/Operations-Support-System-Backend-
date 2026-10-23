package com.ikonex.ibs_api.networkdevice.entity;

import com.ikonex.ibs_api.common.util.BusinessTime;
import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "provisioning_sessions")
public class ProvisioningSession {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "session_token_id", nullable = false, unique = true, length = 100)
    private String sessionTokenId;
    @Column(name = "device_id", nullable = false)
    private Long deviceId;
    @Column(name = "company_id", nullable = false, length = 50)
    private String companyId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ProvisioningSessionStatus status = ProvisioningSessionStatus.PENDING;
    @Column(name = "bootstrap_origin", nullable = false, length = 255)
    private String bootstrapOrigin;
    @Column(name = "wireguard_public_key", length = 100)
    private String wireguardPublicKey;
    @Column(name = "encrypted_wireguard_private_key", columnDefinition = "TEXT")
    private String encryptedWireguardPrivateKey;
    @Column(name = "vpn_ip", nullable = false, length = 50)
    private String vpnIp;
    /** The internet port the office expects, or null: the router finds its uplink itself. */
    @Column(name = "expected_uplink", length = 32)
    private String expectedUplink;
    /** Comma-separated ports that hand the internet on to another router, or null. */
    @Column(name = "downlink_interfaces", length = 160)
    private String downlinkInterfaces;
    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;
    @Column(name = "delivered_at")
    private LocalDateTime deliveredAt;
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist void onCreate() { LocalDateTime now = BusinessTime.nowEat(); createdAt = now; updatedAt = now; }
    @PreUpdate void onUpdate() { updatedAt = BusinessTime.nowEat(); }
    public UUID getId() { return id; } public String getSessionTokenId() { return sessionTokenId; } public void setSessionTokenId(String v) { sessionTokenId = v; }
    public Long getDeviceId() { return deviceId; } public void setDeviceId(Long v) { deviceId = v; }
    public String getCompanyId() { return companyId; } public void setCompanyId(String v) { companyId = v; }
    public ProvisioningSessionStatus getStatus() { return status; } public void setStatus(ProvisioningSessionStatus v) { status = v; }
    public String getBootstrapOrigin() { return bootstrapOrigin; } public void setBootstrapOrigin(String v) { bootstrapOrigin = v; }
    public String getWireguardPublicKey() { return wireguardPublicKey; } public void setWireguardPublicKey(String v) { wireguardPublicKey = v; }
    public String getEncryptedWireguardPrivateKey() { return encryptedWireguardPrivateKey; } public void setEncryptedWireguardPrivateKey(String v) { encryptedWireguardPrivateKey = v; }
    public String getVpnIp() { return vpnIp; } public void setVpnIp(String v) { vpnIp = v; }
    public String getExpectedUplink() { return expectedUplink; } public void setExpectedUplink(String v) { expectedUplink = v; }
    public String getDownlinkInterfaces() { return downlinkInterfaces; } public void setDownlinkInterfaces(String v) { downlinkInterfaces = v; }
    public LocalDateTime getExpiresAt() { return expiresAt; } public void setExpiresAt(LocalDateTime v) { expiresAt = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getDeliveredAt() { return deliveredAt; } public void setDeliveredAt(LocalDateTime v) { deliveredAt = v; }
}
