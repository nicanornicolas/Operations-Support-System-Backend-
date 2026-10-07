package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.networkdevice.client.RouterOsReplies;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.dto.LiveSpeedGaugeResponse;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Track 3 — per-request RouterOS speed probe for the Sessions tab gauges.
 *
 * Resolution chain: users.idxno → PPPoE account family (customer_idxno) →
 * network_device (VPN ip preferred, direct ip fallback) → /interface/monitor-traffic
 * with a two-name fallback for the PPPoE server interface (&lt;pppoe-user&gt; vs pppoe-user).
 * Any failure on both names degrades to an idle (offline) gauge — the cockpit never 5xxs
 * because a router is unreachable.
 */
@Slf4j
@Service
public class SubscriberLiveMetricsService {

    static final int ROUTER_API_TIMEOUT_MS = 2500;
    static final int DEFAULT_ROUTER_PORT = 8728;

    private final CustomerUserRepository customerUserRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final ConnectionFactory connectionFactory;

    @Autowired
    public SubscriberLiveMetricsService(CustomerUserRepository customerUserRepository,
                                        PppoeAccountRepository pppoeAccountRepository,
                                        NetworkDeviceRepository networkDeviceRepository,
                                        AesEncryptionUtil aesEncryptionUtil) {
        this(customerUserRepository, pppoeAccountRepository, networkDeviceRepository,
                aesEncryptionUtil, MikrotikConnection::new);
    }

    SubscriberLiveMetricsService(CustomerUserRepository customerUserRepository,
                                 PppoeAccountRepository pppoeAccountRepository,
                                 NetworkDeviceRepository networkDeviceRepository,
                                 AesEncryptionUtil aesEncryptionUtil,
                                 ConnectionFactory connectionFactory) {
        this.customerUserRepository = customerUserRepository;
        this.pppoeAccountRepository = pppoeAccountRepository;
        this.networkDeviceRepository = networkDeviceRepository;
        this.aesEncryptionUtil = aesEncryptionUtil;
        this.connectionFactory = connectionFactory;
    }

    @FunctionalInterface
    public interface ConnectionFactory {
        MikrotikConnection create(String host, int port, int timeout) throws IOException;
    }

    public LiveSpeedGaugeResponse queryLiveSpeed(Long userIdxno) {
        LocalDateTime sampledAt = BusinessTime.nowEat();
        if (userIdxno == null || customerUserRepository.findById(userIdxno).isEmpty()) {
            throw new ApiException("Customer not found", HttpStatus.NOT_FOUND);
        }

        List<PppoeAccount> accounts = pppoeAccountRepository.findByCustomerIdxno(userIdxno);
        if (accounts.isEmpty()) {
            log.debug("No PPPoE account for customer {}; live gauge stays offline", userIdxno);
            return idle(null, sampledAt);
        }
        PppoeAccount account = accounts.stream()
                .filter(a -> PppoeAccountStatus.ACTIVE.equals(a.getStatus()) && Boolean.TRUE.equals(a.getIsActive()))
                .findFirst()
                .orElse(accounts.get(0));

        Optional<NetworkDevice> deviceOpt = account.getNetworkDeviceId() == null
                ? Optional.empty()
                : networkDeviceRepository.findById(account.getNetworkDeviceId());
        if (deviceOpt.isEmpty()) {
            log.debug("No registered network device for PPPoE account {}; live gauge stays offline", account.getUsername());
            return idle(null, sampledAt);
        }
        NetworkDevice device = deviceOpt.get();

        String host = device.getVpnIp() != null && !device.getVpnIp().isBlank()
                ? device.getVpnIp()
                : device.getIpAddress();
        if (host == null || host.isBlank() || isUnsafeProbeTarget(host)
                || device.getUsername() == null || device.getPassword() == null) {
            log.debug("Router {} has no reachable/validated host or missing credentials; live gauge stays offline",
                    device.getName());
            return idle(device, sampledAt);
        }
        int port = device.getPort() != null && device.getPort() > 0
                ? device.getPort()
                : DEFAULT_ROUTER_PORT;

        String bracketed = "<pppoe-" + account.getUsername() + ">";
        List<Map<String, String>> stats = probe(host, port, device, "=interface=" + bracketed);
        String matchedInterface = bracketed;
        if (stats == null) {
            matchedInterface = "pppoe-" + account.getUsername();
            stats = probe(host, port, device, "=interface=" + matchedInterface);
        }
        if (stats == null) {
            log.debug("Live-speed probe failed on both interface names for customer {} on {}", userIdxno, host);
            return idle(device, sampledAt);
        }

        long rx = 0;
        long tx = 0;
        for (Map<String, String> row : stats) {
            if (!"!re".equals(row.get("type"))) {
                continue;
            }
            rx = parseLongSafe(row.get("rx-bits-per-second"));
            tx = parseLongSafe(row.get("tx-bits-per-second"));
            break;
        }

        return LiveSpeedGaugeResponse.builder()
                .online(true)
                .interfaceName(matchedInterface)
                .downloadMbps(toMbps(tx))
                .uploadMbps(toMbps(rx))
                .downloadBps(tx)
                .uploadBps(rx)
                .routerName(device.getName())
                .sampledAt(sampledAt)
                .build();
    }

    /**
     * Reachability of the customer's own router (CPE), measured from the MikroTik that
     * terminates their PPPoE session: the session's address is pinged four times.
     * Read-only on the router. Never throws for an offline customer or router; the
     * {@code state} field says which link in the chain was missing.
     */
    public Map<String, Object> pingCustomerDevice(Long userIdxno) {
        if (userIdxno == null || customerUserRepository.findById(userIdxno).isEmpty()) {
            throw new ApiException("Customer not found", HttpStatus.NOT_FOUND);
        }
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("checkedAt", BusinessTime.nowEat());
        List<PppoeAccount> accounts = pppoeAccountRepository.findByCustomerIdxno(userIdxno);
        if (accounts.isEmpty()) {
            return state(result, "NO_PPPOE_ACCOUNT", "This customer has no PPPoE account, so there is no session to test.");
        }
        PppoeAccount account = accounts.stream()
                .filter(a -> PppoeAccountStatus.ACTIVE.equals(a.getStatus()) && Boolean.TRUE.equals(a.getIsActive()))
                .findFirst()
                .orElse(accounts.get(0));
        result.put("pppoeUsername", account.getUsername());
        NetworkDevice device = account.getNetworkDeviceId() == null ? null
                : networkDeviceRepository.findById(account.getNetworkDeviceId()).orElse(null);
        String host = device == null ? null
                : device.getVpnIp() != null && !device.getVpnIp().isBlank() ? device.getVpnIp() : device.getIpAddress();
        if (device == null || host == null || host.isBlank() || isUnsafeProbeTarget(host)
                || device.getUsername() == null || device.getPassword() == null) {
            return state(result, "NO_ROUTER", "The PPPoE account is not linked to a router this system can reach.");
        }
        result.put("routerName", device.getName());
        int port = device.getPort() != null && device.getPort() > 0 ? device.getPort() : DEFAULT_ROUTER_PORT;
        // a ping row arrives each second, well inside the read timeout
        try (MikrotikConnection connection = connectionFactory.create(host, port, ROUTER_API_TIMEOUT_MS)) {
            connection.login(device.getUsername(), aesEncryptionUtil.decrypt(device.getPassword()));
            Map<String, String> session = connection.executeCommand("/ppp/active/print", "?name=" + account.getUsername())
                    .stream().filter(RouterOsReplies::isRecord).findFirst().orElse(null);
            if (session == null || session.get("address") == null) {
                return state(result, "SESSION_OFFLINE",
                        "The customer's router is not connected: there is no active PPPoE session on " + device.getName() + ".");
            }
            result.put("sessionAddress", session.get("address"));
            result.put("deviceMac", session.get("caller-id"));
            result.put("sessionUptime", session.get("uptime"));

            int sent = 0;
            int received = 0;
            Integer avgRtt = null;
            Integer maxRtt = null;
            for (Map<String, String> row : connection.executeCommand("/ping", "=address=" + session.get("address"), "=count=4")) {
                if (!RouterOsReplies.isRecord(row)) continue;
                sent = (int) parseLongSafe(row.get("sent"));
                received = (int) parseLongSafe(row.get("received"));
                if (row.get("avg-rtt") != null) avgRtt = RouterOsReplies.durationMillis(row.get("avg-rtt"));
                if (row.get("max-rtt") != null) maxRtt = RouterOsReplies.durationMillis(row.get("max-rtt"));
            }
            result.put("sent", sent);
            result.put("received", received);
            result.put("packetLossPct", sent == 0 ? null : (sent - received) * 100 / sent);
            result.put("avgRttMs", avgRtt);
            result.put("maxRttMs", maxRtt);
            return received > 0
                    ? state(result, "REACHABLE", "The customer's router answers.")
                    : state(result, "NO_REPLY", "The session is up but the router did not answer the ping. "
                            + "Many home routers ignore pings on their internet side, so this alone is not a fault.");
        } catch (Exception ex) {
            log.debug("CPE ping for customer {} via {} failed: {}", userIdxno, device.getName(), ex.getMessage());
            return state(result, "ROUTER_UNREACHABLE", "Router " + device.getName() + " did not answer, so the customer's device could not be tested.");
        }
    }

    private static Map<String, Object> state(Map<String, Object> result, String state, String message) {
        result.put("state", state);
        result.put("message", message);
        return result;
    }

    private static final Pattern IPV4_PATTERN =
            Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");

    /**
     * Rejects loopback, 0.0.0.0, cloud-metadata/link-local (169.254/16) and
     * multicast/reserved destinations. Private RFC1918 and VPN ranges stay
     * allowed — that is where real RouterOS management IPs live.
     */
    private static boolean isUnsafeProbeTarget(String host) {
        if (host == null || host.isBlank()) {
            return true;
        }
        String trimmed = host.trim();
        if ("localhost".equalsIgnoreCase(trimmed) || "::1".equals(trimmed)) {
            return true;
        }
        java.util.regex.Matcher matcher = IPV4_PATTERN.matcher(trimmed);
        if (matcher.matches()) {
            int a = Integer.parseInt(matcher.group(1));
            int b = Integer.parseInt(matcher.group(2));
            if (a == 127 || a == 0) {
                return true;
            }
            if (a == 169 && b == 254) {
                return true;
            }
            if (a >= 224) {
                return true;
            }
        }
        return false;
    }

    private List<Map<String, String>> probe(String host, int port, NetworkDevice device, String interfaceParam) {
        try (MikrotikConnection connection = connectionFactory.create(host, port, ROUTER_API_TIMEOUT_MS)) {
            connection.login(device.getUsername(), aesEncryptionUtil.decrypt(device.getPassword()));
            List<Map<String, String>> response =
                    connection.executeCommand("/interface/monitor-traffic", interfaceParam, "=once=");
            if (response == null || response.isEmpty()) {
                return null;
            }
            boolean hasData = response.stream().anyMatch(row -> "!re".equals(row.get("type"))
                    && (row.containsKey("rx-bits-per-second") || row.containsKey("tx-bits-per-second")));
            return hasData ? response : null;
        } catch (Exception ex) {
            log.debug("Live-speed probe failed on {} for {}: {}", host, device.getName(), ex.getMessage());
            return null;
        }
    }

    private LiveSpeedGaugeResponse idle(NetworkDevice device, LocalDateTime sampledAt) {
        return LiveSpeedGaugeResponse.builder()
                .online(false)
                .downloadMbps(BigDecimal.ZERO)
                .uploadMbps(BigDecimal.ZERO)
                .downloadBps(0L)
                .uploadBps(0L)
                .routerName(device != null ? device.getName() : null)
                .sampledAt(sampledAt)
                .build();
    }

    private BigDecimal toMbps(long bitsPerSecond) {
        return BigDecimal.valueOf(bitsPerSecond)
                .divide(BigDecimal.valueOf(1_000_000), 2, RoundingMode.HALF_UP);
    }

    private long parseLongSafe(String value) {
        if (value == null || value.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }
}