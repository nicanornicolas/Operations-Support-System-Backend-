package com.ikonex.ibs_api.networkdiscovery.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;

public interface NetworkRouterRepository extends JpaRepository<NetworkRouter, Long> {
    Optional<NetworkRouter> findByMacAddress(String macAddress);

    Optional<NetworkRouter> findByCpeMacAddress(String cpeMacAddress);

    List<NetworkRouter> findByParentMikrotikIdAndRouterRole(Long parentMikrotikId, String routerRole);

    boolean existsByMacAddress(String macAddress);
    List<NetworkRouter> findByDiscoveryStatus(String discoveryStatus);
    List<NetworkRouter> findByParentRouterId(Long parentRouterId);
    List<NetworkRouter>
    findByParentMikrotikIdAndParentRouterIdIsNull(
            Long parentMikrotikId
    );
    List<NetworkRouter> findByStationIdxno(Long stationIdxno);
    List<NetworkRouter> findByIdxnoIn(Collection<Long> idxnos);
    List<NetworkRouter> findByCompanyId(String companyId);

    List<NetworkRouter> findByVpnIpAndCompanyId(String vpnIp, String companyId);
}