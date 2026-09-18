package com.ikonex.ibs_api.networkdiscovery.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "network_routers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NetworkRouter {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idxno")
    private Long idxno;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "ip_address", nullable = false)
    private String ipAddress;

    @Column(name = "mac_address")
    private String macAddress;

    @Column(name = "router_type")
    private String routerType;

    @Column(name = "location")
    private String location;

    @Column(name = "status")
    private Boolean status;

    @Column(name = "last_online")
    private LocalDateTime lastOnline;

    @Column(name = "uptime")
    private String uptime;

    @Column(name = "firmware_version")
    private String firmwareVersion;

    @Column(name = "model")
    private String model;

    @Column(name = "serial_number")
    private String serialNumber;

    @Column(name = "capacity")
    private Integer capacity;

    @Column(name = "current_load")
    private Integer currentLoad;

    @Column(name = "parent_mikrotik_id")
    private Long parentMikrotikId;

    @Column(name = "connection_type")
    private String connectionType;

    @Column(name = "interface_uplink")
    private String interfaceUplink;

    @Column(name = "latitude", precision = 10, scale = 6)
    private BigDecimal latitude;

    @Column(name = "longitude", precision = 10, scale = 6)
    private BigDecimal longitude;

    @Column(name = "installation_date")
    private LocalDateTime installationDate;

    @Column(name = "last_maintenance")
    private LocalDateTime lastMaintenance;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Column(name = "date_added")
    private LocalDateTime dateAdded;

    @Column(name = "parent_router_id")
    private Long parentRouterId;

    @Column(name = "hierarchy_level")
    private Integer hierarchyLevel;

    @Column(name = "root_router_id")
    private Long rootRouterId;

    @Column(name = "path", columnDefinition = "TEXT")
    private String path;

    @Column(name = "uplink_router_port")
    private String uplinkRouterPort;

    @Column(name = "downstream_count")
    private Integer downstreamCount;

    @Column(name = "is_gateway")
    private Boolean isGateway;

    @Column(name = "management_ip")
    private String managementIp;

    @Column(name = "management_vlan")
    private Integer managementVlan;

    @Column(name = "last_discovered_at")
    private LocalDateTime lastDiscoveredAt;

    @Column(name = "discovery_status")
    private String discoveryStatus;

    @Column(name = "authentication_status")
    private String authenticationStatus;

    @Column(name = "api_port")
    private Integer apiPort;

    @Column(name = "ssh_port")
    private Integer sshPort;

    @Column(name = "snmp_enabled")
    private Boolean snmpEnabled;

    @Column(name = "wireguard_enabled")
    private Boolean wireguardEnabled;

    @Column(name = "parent_interface")
    private String parentInterface;

    @Column(name = "topology_group")
    private String topologyGroup;

    @Column(name = "node_status")
    private String nodeStatus;

    @Column(name = "auto_discovered")
    private Boolean autoDiscovered;

    @Column(name = "credential_id")
    private Long credentialId;

    @Column(name = "station_idxno")
    private Long stationIdxno;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "router_role", length = 50)
    private String routerRole;

    @Column(name = "cpe_mac_address", length = 20)
    private String cpeMacAddress;

    @Column(name = "bound_pppoe_username", length = 100)
    private String boundPppoeUsername;

    @Column(name = "bound_customer_id")
    private java.util.UUID boundCustomerId;

    @Column(name = "sub_location", length = 50)
    private String subLocation;

    @Column(name = "suffix_letter", length = 1)
    private String suffixLetter;

    @Column(name = "router_username", length = 100)
    private String routerUsername;

    @Column(name = "router_password", columnDefinition = "TEXT")
    private String routerPassword;

    @Column(name = "vpn_ip", length = 50)
    private String vpnIp;

    @Column(name = "wireguard_public_key", length = 100)
    private String wireguardPublicKey;

    @Column(name = "pppoe_enabled")
    private Boolean pppoeEnabled;

    @Column(name = "hotspot_enabled")
    private Boolean hotspotEnabled;

    /**
     * Architectural Guard: guarantees vpn_ip is never null when ip_address is provided.
     */
    @PrePersist
    @PreUpdate
    public void ensureVpnIpPopulated() {
        if ((this.vpnIp == null || this.vpnIp.trim().isEmpty()) && this.ipAddress != null) {
            this.vpnIp = this.ipAddress.trim();
        }
    }
}