package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.LiveSpeedGaugeResponse;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Track 3 — live gauge resolution: customer → PPPoE account → device → monitor-traffic
 * probe with the bracketed-then-unbracketed interface fallback, bits→Mbps math
 * (bits / 1e6, HALF_UP), offline fallback when both probes fail, and guaranteed close
 * of every per-request connection.
 */
class SubscriberLiveMetricsServiceTest {

    private final CustomerUserRepository customerUserRepository = mock(CustomerUserRepository.class);
    private final PppoeAccountRepository pppoeAccountRepository = mock(PppoeAccountRepository.class);
    private final NetworkDeviceRepository networkDeviceRepository = mock(NetworkDeviceRepository.class);
    private final AesEncryptionUtil aesEncryptionUtil = mock(AesEncryptionUtil.class);
    private final List<MikrotikConnection> created = new ArrayList<>();

    private SubscriberLiveMetricsService service(Map<String, List<Map<String, String>>> responses) {
        SubscriberLiveMetricsService.ConnectionFactory factory = (host, port, timeout) -> {
            MikrotikConnection connection = mock(MikrotikConnection.class);
            created.add(connection);
            when(connection.executeCommand(eq("/interface/monitor-traffic"), any(String[].class)))
                    .thenAnswer(invocation -> {
                        String interfaceParam = invocation.getArgument(1);
                        return responses.get(interfaceParam);
                    });
            return connection;
        };
        return new SubscriberLiveMetricsService(customerUserRepository, pppoeAccountRepository,
                networkDeviceRepository, aesEncryptionUtil, factory);
    }

    @Test
    void missingCustomerThrowsNotFound() {
        when(customerUserRepository.findById(99L)).thenReturn(Optional.empty());
        SubscriberLiveMetricsService svc = service(Map.of());
        ApiException ex = assertThrows(ApiException.class, () -> svc.queryLiveSpeed(99L));
        assertEquals(org.springframework.http.HttpStatus.NOT_FOUND, ex.getStatus());
    }

    @Test
    void noAccountReturnsIdle() {
        when(customerUserRepository.findById(1L)).thenReturn(Optional.of(customerUser(1L)));
        when(pppoeAccountRepository.findByCustomerIdxno(1L)).thenReturn(List.of());
        LiveSpeedGaugeResponse result = service(Map.of()).queryLiveSpeed(1L);
        assertFalse(result.isOnline());
        assertEquals(BigDecimal.ZERO, result.getDownloadMbps());
    }

    @Test
    void bracketedProbeSucceedsWithoutFallback() throws Exception {
        Map<String, List<Map<String, String>>> responses = new LinkedHashMap<>();
        responses.put("=interface=<pppoe-user1>", List.of(row("!re", "rx-bits-per-second", "1500000", "tx-bits-per-second", "2500000")));
        when(customerUserRepository.findById(1L)).thenReturn(Optional.of(customerUser(1L)));
        when(pppoeAccountRepository.findByCustomerIdxno(1L)).thenReturn(List.of(account(1L)));
        when(networkDeviceRepository.findById(10L)).thenReturn(Optional.of(device()));
        when(aesEncryptionUtil.decrypt("enc-secret")).thenReturn("plain-secret");

        LiveSpeedGaugeResponse result = service(responses).queryLiveSpeed(1L);

        assertTrue(result.isOnline());
        assertEquals("<pppoe-user1>", result.getInterfaceName());
        assertEquals(0, result.getDownloadMbps().compareTo(new BigDecimal("2.50")));
        assertEquals(0, result.getUploadMbps().compareTo(new BigDecimal("1.50")));
        assertEquals(2_500_000L, result.getDownloadBps());
        assertEquals(1_500_000L, result.getUploadBps());
        assertEquals("R1", result.getRouterName());
        assertEquals(1, created.size());
        verify(created.get(0)).login("admin", "plain-secret");
        verify(created.get(0)).close();
    }

    @Test
    void fallsBackToUnbracketedInterfaceWhenBracketedProbeTraps() {
        Map<String, List<Map<String, String>>> responses = new LinkedHashMap<>();
        responses.put("=interface=<pppoe-user1>", List.of(sentence("!trap", "=message", "no such interface")));
        responses.put("=interface=pppoe-user1", List.of(row("!re", "rx-bits-per-second", "800000", "tx-bits-per-second", "1200000")));
        when(customerUserRepository.findById(1L)).thenReturn(Optional.of(customerUser(1L)));
        when(pppoeAccountRepository.findByCustomerIdxno(1L)).thenReturn(List.of(account(1L)));
        when(networkDeviceRepository.findById(10L)).thenReturn(Optional.of(device()));
        when(aesEncryptionUtil.decrypt("enc-secret")).thenReturn("plain-secret");

        LiveSpeedGaugeResponse result = service(responses).queryLiveSpeed(1L);

        assertTrue(result.isOnline());
        assertEquals("pppoe-user1", result.getInterfaceName());
        assertEquals(0, result.getDownloadMbps().compareTo(new BigDecimal("1.20")));
        assertEquals(0, result.getUploadMbps().compareTo(new BigDecimal("0.80")));
        assertEquals(2, created.size());
        created.forEach(conn -> verify(conn).close());
    }

    @Test
    void mbitsMathUsesHalfUpRounding() {
        Map<String, List<Map<String, String>>> responses = new LinkedHashMap<>();
        responses.put("=interface=<pppoe-user1>", List.of(row("!re", "rx-bits-per-second", "1333333", "tx-bits-per-second", "2666666")));
        when(customerUserRepository.findById(1L)).thenReturn(Optional.of(customerUser(1L)));
        when(pppoeAccountRepository.findByCustomerIdxno(1L)).thenReturn(List.of(account(1L)));
        when(networkDeviceRepository.findById(10L)).thenReturn(Optional.of(device()));
        when(aesEncryptionUtil.decrypt("enc-secret")).thenReturn("plain-secret");

        LiveSpeedGaugeResponse result = service(responses).queryLiveSpeed(1L);

        assertEquals(0, result.getUploadMbps().compareTo(new BigDecimal("1.33")));
        assertEquals(0, result.getDownloadMbps().compareTo(new BigDecimal("2.67")));
    }

    @Test
    void bothProbesFailingReturnsIdleWithZeroedGauge() {
        Map<String, List<Map<String, String>>> responses = new LinkedHashMap<>();
        responses.put("=interface=<pppoe-user1>", null);
        responses.put("=interface=pppoe-user1", List.of(sentence("!trap", "=message", "no such interface")));
        when(customerUserRepository.findById(1L)).thenReturn(Optional.of(customerUser(1L)));
        when(pppoeAccountRepository.findByCustomerIdxno(1L)).thenReturn(List.of(account(1L)));
        when(networkDeviceRepository.findById(10L)).thenReturn(Optional.of(device()));
        when(aesEncryptionUtil.decrypt("enc-secret")).thenReturn("plain-secret");

        LiveSpeedGaugeResponse result = service(responses).queryLiveSpeed(1L);

        assertFalse(result.isOnline());
        assertEquals(BigDecimal.ZERO, result.getDownloadMbps());
        assertEquals(BigDecimal.ZERO, result.getUploadMbps());
        assertEquals(0L, result.getDownloadBps());
        assertEquals("R1", result.getRouterName());
        created.forEach(conn -> verify(conn).close());
    }

    @Test
    void missingDeviceCredentialsReturnsIdleWithoutConnecting() {
        when(customerUserRepository.findById(1L)).thenReturn(Optional.of(customerUser(1L)));
        when(pppoeAccountRepository.findByCustomerIdxno(1L)).thenReturn(List.of(account(1L)));
        NetworkDevice device = device();
        device.setUsername(null);
        when(networkDeviceRepository.findById(10L)).thenReturn(Optional.of(device));

        LiveSpeedGaugeResponse result = service(Map.of()).queryLiveSpeed(1L);

        assertFalse(result.isOnline());
        assertTrue(created.isEmpty());
    }

    @Test
    void prefersActiveAccountWhenCustomerHasMultipleAccounts() {
        Map<String, List<Map<String, String>>> responses = new LinkedHashMap<>();
        responses.put("=interface=<pppoe-active-user>",
                List.of(row("!re", "rx-bits-per-second", "900000", "tx-bits-per-second", "1800000")));
        when(customerUserRepository.findById(1L)).thenReturn(Optional.of(customerUser(1L)));
        PppoeAccount suspended = account(1L);
        suspended.setUsername("suspended-user");
        suspended.setNetworkDeviceId(9L);
        suspended.setStatus(PppoeAccountStatus.SUSPENDED);
        suspended.setIsActive(false);
        PppoeAccount active = account(1L);
        active.setUsername("active-user");
        active.setNetworkDeviceId(10L);
        active.setIsActive(true);
        when(pppoeAccountRepository.findByCustomerIdxno(1L)).thenReturn(List.of(suspended, active));
        when(networkDeviceRepository.findById(10L)).thenReturn(Optional.of(device()));
        when(aesEncryptionUtil.decrypt("enc-secret")).thenReturn("plain-secret");

        LiveSpeedGaugeResponse result = service(responses).queryLiveSpeed(1L);

        assertTrue(result.isOnline());
        assertEquals("<pppoe-active-user>", result.getInterfaceName());
        assertEquals(0, result.getDownloadMbps().compareTo(new BigDecimal("1.80")));
    }

    @Test
    void unsafeProbeTargetsAreRejectedWithoutConnecting() {
        when(customerUserRepository.findById(1L)).thenReturn(Optional.of(customerUser(1L)));
        when(pppoeAccountRepository.findByCustomerIdxno(1L)).thenReturn(List.of(account(1L)));
        NetworkDevice device = device();
        device.setVpnIp("127.0.0.1");
        when(networkDeviceRepository.findById(10L)).thenReturn(Optional.of(device));

        LiveSpeedGaugeResponse result = service(Map.of()).queryLiveSpeed(1L);

        assertFalse(result.isOnline());
        assertTrue(created.isEmpty());
    }

    private static CustomerUser customerUser(Long idxno) {
        return CustomerUser.builder()
                .idxno(idxno)
                .username("user1")
                .isActive(true)
                .build();
    }

    private static PppoeAccount account(Long idxno) {
        return PppoeAccount.builder()
                .customerIdxno(idxno)
                .username("user1")
                .networkDeviceId(10L)
                .routerIp("10.0.0.1")
                .status(PppoeAccountStatus.ACTIVE)
                .build();
    }

    private static NetworkDevice device() {
        NetworkDevice device = new NetworkDevice();
        device.setId(10L);
        device.setName("R1");
        device.setIpAddress("10.0.0.1");
        device.setUsername("admin");
        device.setPassword("enc-secret");
        return device;
    }

    private static Map<String, String> row(String type, String... attributes) {
        Map<String, String> sentence = new LinkedHashMap<>();
        sentence.put("type", type);
        for (int i = 0; i + 1 < attributes.length; i += 2) {
            sentence.put(attributes[i], attributes[i + 1]);
        }
        return sentence;
    }

    private static Map<String, String> sentence(String type, String... attributes) {
        return row(type, attributes);
    }
}