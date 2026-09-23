package com.ikonex.ibs_api.networkdevice.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Masked DHCP-lease entry returned by the public captive-portal device
 * discovery endpoint. The MAC is masked (EE:4A:09:1A:xx:xx) so a caller can
 * recognise "their" TV while never obtaining a full hardware address.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NearbyDeviceResponse {

    private String hostname;
    private String macAddress;
    private String interfaceName;
    private String address;
    private String expiresAfter;
}