package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.networkdevice.client.RouterOsReplies;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.service.RouterApiLoginResolver;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * On-demand reads straight from a router over the RouterOS API, for the NAS &
 * Routers drawer: interfaces with live traffic rates, and who is online right now.
 * Unlike the telemetry snapshots these are not persisted.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RouterLiveService {

    private final RouterScopeGuard routerScopeGuard;
    private final RouterApiLoginResolver routerApiLoginResolver;
    private final MikrotikClientManager mikrotikClientManager;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final CustomerUserRepository customerUserRepository;

    public List<Map<String, Object>> interfaces(Long routerIdxno) {
        NetworkRouter router = routerScopeGuard.require(routerIdxno);
        try (MikrotikConnection conn = open(router)) {
            List<Map<String, String>> rows = records(conn.executeCommand("/interface/print"));

            // One monitor-traffic sample for every running interface gives current bps.
            List<String> running = rows.stream()
                    .filter(r -> "true".equals(r.get("running")) && !"true".equals(r.get("disabled")))
                    .map(r -> r.get("name"))
                    .filter(n -> n != null && !n.isBlank())
                    .toList();
            Map<String, Map<String, String>> rates = Map.of();
            if (!running.isEmpty()) {
                try {
                    rates = records(conn.executeCommand("/interface/monitor-traffic",
                            "=interface=" + String.join(",", running), "=once="))
                            .stream()
                            .filter(r -> r.get("name") != null)
                            .collect(Collectors.toMap(r -> r.get("name"), Function.identity(), (a, b) -> a));
                } catch (Exception e) {
                    log.debug("monitor-traffic failed on router {}: {}", router.getName(), e.getMessage());
                }
            }

            List<Map<String, Object>> result = new ArrayList<>();
            for (Map<String, String> row : rows) {
                Map<String, String> rate = rates.getOrDefault(row.get("name"), Map.of());
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", row.get("name"));
                item.put("type", row.get("type"));
                item.put("comment", row.get("comment"));
                item.put("macAddress", row.get("mac-address"));
                item.put("running", "true".equals(row.get("running")));
                item.put("disabled", "true".equals(row.get("disabled")));
                item.put("lastLinkUpTime", row.get("last-link-up-time"));
                item.put("rxBytes", parseLong(row.get("rx-byte")));
                item.put("txBytes", parseLong(row.get("tx-byte")));
                item.put("rxBitsPerSecond", parseLong(rate.get("rx-bits-per-second")));
                item.put("txBitsPerSecond", parseLong(rate.get("tx-bits-per-second")));
                result.add(item);
            }
            return result;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw unreachable(router, e);
        }
    }

    public Map<String, Object> sessions(Long routerIdxno) {
        NetworkRouter router = routerScopeGuard.require(routerIdxno);
        List<Map<String, String>> pppoe;
        List<Map<String, String>> hotspot;
        try (MikrotikConnection conn = open(router)) {
            pppoe = records(conn.executeCommand("/ppp/active/print"));
            hotspot = records(conn.executeCommand("/ip/hotspot/active/print"));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw unreachable(router, e);
        }

        Map<String, CustomerUser> customersByPppoeUser = customersForPppoeUsers(router, pppoe);

        List<Map<String, Object>> pppoeRows = new ArrayList<>();
        for (Map<String, String> s : pppoe) {
            Map<String, Object> item = new LinkedHashMap<>();
            String username = s.get("name");
            item.put("username", username);
            item.put("address", s.get("address"));
            item.put("callerId", s.get("caller-id"));
            item.put("service", s.get("service"));
            item.put("uptime", s.get("uptime"));
            CustomerUser customer = customersByPppoeUser.get(username);
            item.put("customerId", customer != null ? customer.getIdxno() : null);
            item.put("customerName", customer != null ? displayName(customer) : null);
            item.put("customerPhone", customer != null ? customer.getPhoneNumber() : null);
            pppoeRows.add(item);
        }

        List<Map<String, Object>> hotspotRows = new ArrayList<>();
        for (Map<String, String> s : hotspot) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("username", s.get("user"));
            item.put("address", s.get("address"));
            item.put("macAddress", s.get("mac-address"));
            item.put("uptime", s.get("uptime"));
            item.put("loginBy", s.get("login-by"));
            item.put("bytesIn", parseLong(s.get("bytes-in")));
            item.put("bytesOut", parseLong(s.get("bytes-out")));
            hotspotRows.add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pppoe", pppoeRows);
        result.put("hotspot", hotspotRows);
        return result;
    }

    /** PPPoE usernames on this router resolved to billing customers of the router's company. */
    private Map<String, CustomerUser> customersForPppoeUsers(NetworkRouter router, List<Map<String, String>> sessions) {
        List<String> usernames = sessions.stream().map(s -> s.get("name")).filter(n -> n != null && !n.isBlank()).toList();
        if (usernames.isEmpty()) return Map.of();
        List<PppoeAccount> accounts = pppoeAccountRepository.findByUsernameIn(usernames).stream()
                .filter(a -> router.getCompanyId() == null || router.getCompanyId().equalsIgnoreCase(a.getCompanyId()))
                .filter(a -> a.getCustomerIdxno() != null)
                .toList();
        Map<Long, CustomerUser> customers = customerUserRepository
                .findAllById(accounts.stream().map(PppoeAccount::getCustomerIdxno).distinct().toList())
                .stream()
                .collect(Collectors.toMap(CustomerUser::getIdxno, Function.identity()));
        Map<String, CustomerUser> result = new LinkedHashMap<>();
        for (PppoeAccount account : accounts) {
            CustomerUser customer = customers.get(account.getCustomerIdxno());
            if (customer != null) result.putIfAbsent(account.getUsername(), customer);
        }
        return result;
    }

    private MikrotikConnection open(NetworkRouter router) {
        RouterApiLoginResolver.ApiLogin login = routerApiLoginResolver.resolve(router)
                .orElseThrow(() -> new ApiException(
                        "No RouterOS API login is stored for this router — re-run onboarding or add credentials",
                        HttpStatus.CONFLICT));
        return mikrotikClientManager.openConnectionPlaintext(login.host(), login.port(), login.username(), login.password());
    }

    private static ApiException unreachable(NetworkRouter router, Exception e) {
        log.warn("Live read from router {} failed: {}", router.getName(), e.getMessage());
        return new ApiException("Router " + router.getName() + " did not answer over the RouterOS API: " + e.getMessage(),
                HttpStatus.BAD_GATEWAY);
    }

    private static List<Map<String, String>> records(List<Map<String, String>> reply) {
        return reply.stream().filter(RouterOsReplies::isRecord).toList();
    }

    private static String displayName(CustomerUser c) {
        if (c.getFullName() != null && !c.getFullName().isBlank()) return c.getFullName();
        String joined = ((c.getFirstname() == null ? "" : c.getFirstname()) + " "
                + (c.getOtherName() == null ? "" : c.getOtherName())).trim();
        return joined.isBlank() ? c.getUsername() : joined;
    }

    private static Long parseLong(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
