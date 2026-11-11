package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;
import com.ikonex.ibs_api.networkdevice.service.WireGuardService;
import com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Removes a router from the Routers (Edge) page under the owner's rule (2026-10-09, kept
 * 2026-11-11): a router with history is retired, never deleted (hidden, its name and tunnel
 * address free again); one without history is deleted.
 * <p>
 * The MikroTik record beside it (network_device, the one customers and sales hang off) goes
 * through {@link NetworkDeviceService#deleteDevice}, which applies the same rule and also
 * retires this record when they share a tunnel address. Until 2026-11-11 this page deleted the
 * record outright and only switched the MikroTik record off, which failed on a router with
 * tickets, equipment or ownership rows and left its tunnel and WireGuard peer behind.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EdgeRouterRemovalService {

    static final String RETIRED = "RETIRED";

    /** Rows that keep a router's history; any of them means retire, not delete. */
    private static final List<String> HISTORY_QUERIES = List.of(
            "SELECT count(*) FROM network_outages WHERE router_idxno = ?",
            "SELECT count(*) FROM tickets WHERE router_id = ?",
            "SELECT count(*) FROM asset_item WHERE linked_network_router_idxno = ?",
            "SELECT count(*) FROM router_ownership_history WHERE router_id = ?");

    private final NetworkRouterRepository routerRepository;
    private final NetworkDeviceRepository deviceRepository;
    private final NetworkDeviceService deviceService;
    private final WireGuardService wireGuardService;
    private final TunnelIpAllocator tunnelIpAllocator;
    private final JdbcTemplate jdbcTemplate;

    public record Outcome(String name, boolean retired) {
    }

    @Transactional
    public Outcome remove(NetworkRouter router) {
        Long idxno = router.getIdxno();
        String name = router.getName();

        boolean deviceRetired = false;
        Optional<NetworkDevice> linked = linkedDevice(router);
        if (linked.isPresent() && !Boolean.FALSE.equals(linked.get().getActive())) {
            // refuses (409) while PPPoE accounts are homed on it, with the reason
            Map<String, Object> outcome = deviceService.deleteDevice(linked.get().getId());
            deviceRetired = Boolean.TRUE.equals(outcome.get("retired"));
        } else if (linked.isPresent()) {
            deviceRetired = true; // already retired: its customers are history
        }

        NetworkRouter current = routerRepository.findById(idxno).orElse(null);
        if (current == null) {
            return new Outcome(name, deviceRetired);
        }
        if (deviceRetired || hasHistory(idxno)) {
            retire(current);
            log.info("[ROUTERS] retired edge router {} (#{})", name, idxno);
            return new Outcome(name, true);
        }
        releaseTunnel(current);
        routerRepository.delete(current);
        routerRepository.flush();
        log.info("[ROUTERS] deleted edge router {} (#{})", name, idxno);
        return new Outcome(name, false);
    }

    /** The MikroTik record of the same company with this router's tunnel address, else its address. */
    private Optional<NetworkDevice> linkedDevice(NetworkRouter router) {
        String company = router.getCompanyId();
        if (router.getVpnIp() != null && !router.getVpnIp().isBlank()) {
            Optional<NetworkDevice> byTunnel = deviceRepository.findAll().stream()
                    .filter(d -> router.getVpnIp().equals(d.getVpnIp()))
                    .filter(d -> company == null || company.equalsIgnoreCase(d.getCompanyId()))
                    .findFirst();
            if (byTunnel.isPresent()) {
                return byTunnel;
            }
        }
        if (router.getIpAddress() == null || router.getIpAddress().isBlank()) {
            return Optional.empty();
        }
        return deviceRepository.findByIpAddress(router.getIpAddress())
                .filter(d -> company == null || company.equalsIgnoreCase(d.getCompanyId()));
    }

    private boolean hasHistory(Long idxno) {
        for (String query : HISTORY_QUERIES) {
            try {
                Long count = jdbcTemplate.queryForObject(query, Long.class, idxno);
                if (count != null && count > 0) {
                    return true;
                }
            } catch (RuntimeException ex) {
                // a table that cannot be read is treated as history: retiring loses nothing
                log.warn("[ROUTERS] history check failed for router #{} ({}): {}", idxno, query, ex.getMessage());
                return true;
            }
        }
        return false;
    }

    private void retire(NetworkRouter router) {
        if (RETIRED.equals(router.getNodeStatus())) {
            return;
        }
        releaseTunnel(router);
        String mark = " (retired #" + router.getIdxno() + ")";
        router.setStatus(false);
        router.setNodeStatus(RETIRED);
        router.setWireguardEnabled(false);
        if (router.getIpAddress() != null && !router.getIpAddress().contains("(retired")) {
            router.setIpAddress(router.getIpAddress() + mark);
        }
        if (router.getName() != null && !router.getName().endsWith("-RETIRED")) {
            router.setName(router.getName() + "-RETIRED");
        }
        routerRepository.saveAndFlush(router);
    }

    /** Frees the router's tunnel address and removes its WireGuard peer from the server. */
    private void releaseTunnel(NetworkRouter router) {
        String key = router.getWireguardPublicKey();
        if (key != null && !key.isBlank()) {
            try {
                wireGuardService.removePeer(key);
            } catch (RuntimeException ex) {
                log.warn("[ROUTERS] WireGuard peer of {} not removed: {}", router.getName(), ex.getMessage());
            }
            router.setWireguardPublicKey(null);
        }
        if (router.getVpnIp() != null && !router.getVpnIp().isBlank()) {
            tunnelIpAllocator.release(router.getVpnIp());
            router.setVpnIp(null);
        }
    }
}
