package com.ikonex.ibs_api.networkdevice.repository;

import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface NetworkDeviceRepository extends JpaRepository<NetworkDevice, Long> {

    List<NetworkDevice> findByActiveTrue();

    Optional<NetworkDevice> findByIpAddress(String ipAddress);

    boolean existsByIpAddress(String ipAddress);
    Optional<NetworkDevice> findByIpAddressAndWireguardStatus(String ipAddress, String wireguardStatus);
    
    Optional<NetworkDevice> findTopByVpnIpNotNullOrderByVpnIpDesc();
    
    boolean existsByWireguardPublicKey(String wireguardPublicKey);
 
    Optional<NetworkDevice> findByWireguardPublicKey(String wireguardPublicKey);
}