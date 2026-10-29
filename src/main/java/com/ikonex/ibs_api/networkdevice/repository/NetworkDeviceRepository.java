package com.ikonex.ibs_api.networkdevice.repository;

import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
public interface NetworkDeviceRepository extends JpaRepository<NetworkDevice, Long> {

    /**
     * Writes only the health columns. The health check reads every router at the start of
     * its round and probes them one by one; saving the whole record wrote back what it had
     * read, undoing anything changed meanwhile (2026-10-16: a router linked during a round
     * lost its tunnel key and "connected" status, so it could neither be restored on the
     * server nor linked again).
     */
    @Modifying
    @Transactional
    @Query("UPDATE NetworkDevice d SET d.lastCheckedAt = :checkedAt, d.online = :online, "
            + "d.apiAuthenticated = :apiAuthenticated, d.healthDetail = :healthDetail, d.lastSeenAt = :lastSeenAt, "
            + "d.jsonrecord = :jsonrecord, d.cpuLoad = :cpuLoad, d.uptime = :uptime WHERE d.id = :id")
    int writeHealth(@Param("id") Long id,
                    @Param("checkedAt") java.time.LocalDateTime checkedAt,
                    @Param("online") Boolean online,
                    @Param("apiAuthenticated") Boolean apiAuthenticated,
                    @Param("healthDetail") String healthDetail,
                    @Param("lastSeenAt") java.time.LocalDateTime lastSeenAt,
                    @Param("jsonrecord") String jsonrecord,
                    @Param("cpuLoad") String cpuLoad,
                    @Param("uptime") String uptime);

    List<NetworkDevice> findByActiveTrue();

    List<NetworkDevice> findByActiveTrueAndArpDiscoveryEnabledTrue();

    Optional<NetworkDevice> findByIpAddress(String ipAddress);

    Optional<NetworkDevice> findByPublicId(java.util.UUID publicId);

    Optional<NetworkDevice> findByNameAndCompanyId(String name, String companyId);

    List<NetworkDevice> findByIpAddressIn(List<String> ipAddresses);

    List<NetworkDevice> findByNameIn(List<String> names);

    Optional<NetworkDevice> findFirstByActiveTrueAndDeviceTypeIgnoreCaseOrderByIdAsc(String deviceType);

    List<NetworkDevice> findByActiveTrueAndDeviceTypeIgnoreCase(String deviceType);

    List<NetworkDevice> findByActiveTrueAndDeviceTypeIgnoreCaseAndNameIgnoreCase(String deviceType, String name);

    @Query("SELECT d FROM NetworkDevice d WHERE d.active = true " +
           "AND LOWER(d.deviceType) = 'mikrotik' " +
           "AND (d.hotspotSubnet LIKE CONCAT(:ipPrefix, '.%') OR d.ipAddress LIKE CONCAT(:ipPrefix, '.%')) " +
           "ORDER BY CASE WHEN d.hotspotSubnet IS NULL THEN 1 ELSE 0 END, d.id")
    List<NetworkDevice> findActiveMikrotikCandidatesByIpPrefix(@Param("ipPrefix") String ipPrefix);

    boolean existsByIpAddress(String ipAddress);
    Optional<NetworkDevice> findByIpAddressAndWireguardStatus(String ipAddress, String wireguardStatus);
    
    Optional<NetworkDevice> findTopByVpnIpNotNullOrderByVpnIpDesc();
    
    boolean existsByWireguardPublicKey(String wireguardPublicKey);
 
    Optional<NetworkDevice> findByWireguardPublicKey(String wireguardPublicKey);

    List<NetworkDevice> findByStationIdAndCompanyId(String stationId, String companyId);
    List<NetworkDevice> findByActiveTrueAndStationIdAndCompanyId(String stationId, String companyId);

    List<NetworkDevice> findByActiveTrueAndCompanyId(String companyId);

    List<NetworkDevice> findByCompanyIdIgnoreCase(String companyId);
    List<NetworkDevice> findByActiveTrueAndCompanyIdIgnoreCase(String companyId);

    long countByActiveTrue();
    long countByOnlineTrue();
    long countByOnlineFalse();
    long countByDeviceTypeIgnoreCase(String deviceType);
}
