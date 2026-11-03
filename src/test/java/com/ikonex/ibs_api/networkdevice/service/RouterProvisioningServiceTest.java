package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.network.infrastructure.repository.StationRepository;
import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenRequest;
import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenResponse;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.entity.ProvisioningSession;
import com.ikonex.ibs_api.networkdevice.entity.ProvisioningSessionStatus;
import com.ikonex.ibs_api.networkdevice.portal.HotspotLoginPageService;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.repository.ProvisioningSessionRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RouterProvisioningServiceTest {

    private static final String COMPANY = "CMP-ADR-001";
    private static final String BASE = "https://api.example.test";

    private NetworkDeviceRepository devices;
    private NetworkRouterRepository routers;
    private ProvisioningSessionRepository sessions;
    private WireGuardService wireGuard;
    private TunnelIpAllocator allocator;
    private HotspotLoginPageService loginPages;
    private RouterProvisioningService service;
    private final List<ProvisioningSession> savedSessions = new ArrayList<>();
    private NetworkDevice storedDevice;
    private NetworkRouter storedRouter;

    @BeforeEach
    void setUp() {
        devices = mock(NetworkDeviceRepository.class);
        routers = mock(NetworkRouterRepository.class);
        sessions = mock(ProvisioningSessionRepository.class);
        wireGuard = mock(WireGuardService.class);
        allocator = mock(TunnelIpAllocator.class);
        loginPages = mock(HotspotLoginPageService.class);
        AesEncryptionUtil encryption = mock(AesEncryptionUtil.class);
        when(encryption.encrypt(anyString())).thenAnswer(call -> "enc:" + call.getArgument(0));
        when(encryption.decrypt(anyString())).thenAnswer(call -> ((String) call.getArgument(0)).substring(4));
        when(allocator.allocate(anyString())).thenReturn("10.8.16.1");
        when(devices.save(any())).thenAnswer(call -> {
            storedDevice = call.getArgument(0);
            if (storedDevice.getId() == null) ReflectionTestUtils.setField(storedDevice, "id", 77L);
            return storedDevice;
        });
        when(devices.findById(77L)).thenAnswer(call -> Optional.ofNullable(storedDevice));
        when(routers.save(any())).thenAnswer(call -> {
            storedRouter = call.getArgument(0);
            if (storedRouter.getIdxno() == null) storedRouter.setIdxno(900L);
            return storedRouter;
        });
        when(routers.findByVpnIpAndCompanyId(anyString(), anyString()))
                .thenAnswer(call -> storedRouter == null ? List.of() : List.of(storedRouter));
        when(sessions.save(any())).thenAnswer(call -> {
            savedSessions.add(call.getArgument(0));
            return call.getArgument(0);
        });
        when(sessions.findBySessionTokenId(anyString())).thenAnswer(call -> savedSessions.stream()
                .filter(session -> session.getSessionTokenId().equals(call.getArgument(0))).findFirst());
        when(loginPages.fetchUrl(any(), any())).thenReturn(Optional.of(BASE + "/api/v1/hotspot/branding/router/rid/login.html?sig=s"));

        ScriptTemplateEngine engine = new ScriptTemplateEngine();
        ReflectionTestUtils.setField(engine, "jwtSecret", "TestOnlyJwtSigningSecretMustHaveAtLeastThirtyTwoCharacters");
        ReflectionTestUtils.setField(engine, "radiusSecret", "radius-secret");
        ReflectionTestUtils.setField(engine, "serverPublicKey", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        ReflectionTestUtils.setField(engine, "serverEndpoint", "198.51.100.10:51820");
        ReflectionTestUtils.setField(engine, "tunnelCidr", "10.8.0.0/16");
        ReflectionTestUtils.setField(engine, "controllerTunnelIp", "10.8.0.1");

        service = new RouterProvisioningService(devices, routers, sessions, mock(StationRepository.class),
                mock(CompanyRepository.class), engine, wireGuard, loginPages, encryption, allocator,
                BASE, "https://portal.example.test/hotspot", 60, false);
    }

    private static BootstrapTokenRequest request(String identity) {
        BootstrapTokenRequest request = new BootstrapTokenRequest();
        request.setIdentity(identity);
        request.setAcknowledgeDestructiveReset(true);
        return request;
    }

    private static String tokenOf(BootstrapTokenResponse response) {
        String command = response.fetchCommand();
        int start = command.indexOf("token=") + 6;
        return command.substring(start, command.indexOf('&', start));
    }

    @Test
    void registrationNeedsOnlyANameAndUsesTheTunnelAddressEverywhere() {
        BootstrapTokenRequest request = request("westlands-02");
        request.setIpAddress("192.168.88.1");

        BootstrapTokenResponse response = service.createBootstrapToken(request, COMPANY, null);

        assertEquals("10.8.16.1", response.allocatedVpnIp());
        assertEquals("10.8.16.1", storedDevice.getIpAddress(), "the router's own LAN address is never stored");
        assertEquals(COMPANY, storedDevice.getCompanyId());
        assertEquals("ibs-api", storedDevice.getUsername());
        assertTrue(storedDevice.getPassword().length() > 20);
        assertTrue(storedDevice.getSnmpCommunity().startsWith("ibs-"));
        assertEquals(77L, response.routerId());
        assertEquals(900L, response.routerIdxno());
        assertEquals("10.8.16.1", storedRouter.getVpnIp());
        assertEquals(storedDevice.getPassword(), storedRouter.getRouterPassword());
        assertTrue(response.fetchCommand().startsWith("/tool fetch url=(\"" + BASE + "/api/v1/provision/bootstrap?token="));
        // the router adds its own RouterOS version (the text before the first space) to the fetch
        assertTrue(response.fetchCommand().contains("&ros=\" . [:pick [/system resource get version] 0 "
                + "[:find ([/system resource get version] . \" \") \" \"]]) dst-path=ibs-init.rsc"));
        // the import runs detached from the terminal session, which the script itself interrupts
        assertTrue(response.fetchCommand().contains(":execute script=\"/import ibs-init.rsc\" file=ibs-ztp-result"));
    }

    @Test
    void registrationWithoutACompanyIsABadRequestWithItsReason() {
        ApiException refused = assertThrows(ApiException.class,
                () -> service.createBootstrapToken(request("westlands-02"), null, null));

        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
        assertTrue(refused.getMessage().startsWith("Company scope is required"));
        verify(devices, never()).save(any());
    }

    @Test
    void aRouterSetUpByHandIsNeverTakenOverByName() {
        NetworkDevice live = new NetworkDevice();
        ReflectionTestUtils.setField(live, "id", 54L);
        live.setName("ADRINOLD-WESTLANDS");
        live.setIpAddress("10.8.1.11");
        when(devices.findByNameAndCompanyId("ADRINOLD-WESTLANDS", COMPANY)).thenReturn(Optional.of(live));

        assertThrows(ApiException.class, () -> service.createBootstrapToken(request("ADRINOLD-WESTLANDS"), COMPANY, null));
        verify(devices, never()).save(any());
        verify(allocator, never()).allocate(anyString());
    }

    @Test
    void theScriptIsServedUntilTheRouterReportsBackAndNeverAfter() {
        String token = tokenOf(service.createBootstrapToken(request("westlands-02"), COMPANY, null));

        String script = service.deliverProvisioningScript(token);
        assertTrue(script.contains("/system identity set name=\"westlands-02\""));
        assertTrue(script.contains("src-address=\"10.8.16.1\""));
        assertTrue(script.contains("bootstrap/complete?token=" + token));
        assertEquals(ProvisioningSessionStatus.DELIVERED, savedSessions.get(0).getStatus());
        assertEquals("PROVISIONED", storedDevice.getWireguardStatus());
        verify(wireGuard).registerZtpPeer(storedDevice.getWireguardPublicKey(), "10.8.16.1");

        // a retry before completion gets the same key pair
        String again = service.deliverProvisioningScript(token);
        assertEquals(script, again);

        assertTrue(service.completeProvisioning(token));
        assertEquals(ProvisioningSessionStatus.COMPLETED, savedSessions.get(0).getStatus());
        assertNull(savedSessions.get(0).getEncryptedWireguardPrivateKey());
        assertEquals("CONNECTED", storedDevice.getWireguardStatus());
        assertEquals("ONLINE", storedRouter.getNodeStatus());
        // without this the telemetry collector skips the router and its page shows it offline
        assertEquals("AUTHENTICATED", storedRouter.getAuthenticationStatus());

        assertFalse(service.completeProvisioning(token));
        assertFalse(service.deliverProvisioningScript(token).contains("private-key"), "a spent token serves no keys");
    }

    @Test
    void aRouterTooOldForTheScriptIsRefusedBeforeAnythingChangesAndTheCommandStaysUsable() {
        String token = tokenOf(service.createBootstrapToken(request("westlands-02"), COMPANY, null));

        String refused = service.deliverProvisioningScript(token, "6.49.20");
        assertTrue(refused.contains("rejected (ROUTEROS_TOO_OLD)"));
        assertTrue(refused.contains("This router runs RouterOS 6.49. Upgrade it to RouterOS 7.14 or later"));
        assertFalse(refused.contains("private-key"));
        assertTrue(service.deliverProvisioningScript(token, "7.12.1").contains("rejected (ROUTEROS_TOO_OLD)"));
        verify(wireGuard, never()).registerZtpPeer(anyString(), anyString());
        assertEquals(ProvisioningSessionStatus.PENDING, savedSessions.get(0).getStatus());

        // upgraded, the same command works
        assertTrue(service.deliverProvisioningScript(token, "7.20.8").contains("private-key"));
        assertEquals(ProvisioningSessionStatus.DELIVERED, savedSessions.get(0).getStatus());
    }

    @Test
    void aVersionThatCannotBeReadIsLeftToTheScriptsOwnCheck() {
        String token = tokenOf(service.createBootstrapToken(request("westlands-02"), COMPANY, null));
        assertTrue(service.deliverProvisioningScript(token, "").contains("private-key"));
    }

    @Test
    void aRouterWithoutAHotspotIsRecordedWithItsHotspotOff() {
        String token = tokenOf(service.createBootstrapToken(request("hap-lite"), COMPANY, null));
        service.deliverProvisioningScript(token, "7.20.8");

        assertTrue(service.completeProvisioning(token, true));

        assertEquals(Boolean.FALSE, storedRouter.getHotspotEnabled());
        assertEquals(ProvisioningSessionStatus.COMPLETED, savedSessions.get(0).getStatus());
    }

    @Test
    void aRouterWithAHotspotKeepsIt() {
        String token = tokenOf(service.createBootstrapToken(request("rb4011"), COMPANY, null));
        Boolean before = storedRouter.getHotspotEnabled();
        service.deliverProvisioningScript(token, "7.20.8");

        assertTrue(service.completeProvisioning(token));

        assertEquals(before, storedRouter.getHotspotEnabled());
    }

    @Test
    void relinkingARouterWhoseRecordLostItsKeyFreesTheAddressFromTheEarlierPeer() {
        // first linking, completed
        when(devices.findByNameAndCompanyId("tukutane-k", COMPANY)).thenAnswer(call -> Optional.ofNullable(storedDevice));
        String first = tokenOf(service.createBootstrapToken(request("tukutane-k"), COMPANY, null));
        service.deliverProvisioningScript(first);
        String firstKey = storedDevice.getWireguardPublicKey();
        assertTrue(service.completeProvisioning(first));
        // what happened on production: the record was written over and lost its key and status
        storedDevice.setWireguardPublicKey(null);
        storedDevice.setWireguardStatus("ZTP_PENDING");
        when(sessions.findByDeviceIdAndStatusIn(org.mockito.ArgumentMatchers.eq(77L), any()))
                .thenAnswer(call -> savedSessions.stream()
                        .filter(session -> ((List<?>) call.getArgument(1)).contains(session.getStatus()))
                        .toList());

        String again = tokenOf(service.createBootstrapToken(request("tukutane-k"), COMPANY, null));
        String script = service.deliverProvisioningScript(again);

        assertTrue(script.contains("private-key"), "the router is linked again");
        verify(wireGuard).removePeer(firstKey);
        verify(wireGuard).registerZtpPeer(storedDevice.getWireguardPublicKey(), "10.8.16.1");
        assertEquals("10.8.16.1", storedDevice.getVpnIp(), "the router keeps its tunnel address");
    }

    @Test
    void aPeerThatCannotBeRegisteredServesNoScript() {
        String token = tokenOf(service.createBootstrapToken(request("westlands-02"), COMPANY, null));
        org.mockito.Mockito.doThrow(new IllegalStateException("address already held"))
                .when(wireGuard).registerZtpPeer(anyString(), anyString());

        String script = service.deliverProvisioningScript(token);

        assertFalse(script.contains("private-key"));
        assertTrue(script.contains("rejected"));
    }

    @Test
    void tokensOfAnotherPurposeOrCompanyAreRefused() {
        assertNull(service.companyOf("not-a-token"));
        String token = tokenOf(service.createBootstrapToken(request("westlands-02"), COMPANY, null));
        assertEquals(COMPANY, service.companyOf(token));
        assertNotNull(savedSessions.get(0));
        savedSessions.get(0).setCompanyId("CMP-BDK-001");

        assertFalse(service.deliverProvisioningScript(token).contains("private-key"));
    }

    @Test
    void everyRefusalTellsTheRouterWhy() {
        String first = tokenOf(service.createBootstrapToken(request("westlands-02"), COMPANY, null));
        // the same router registered again: the first command is replaced
        when(devices.findByNameAndCompanyId("westlands-02", COMPANY)).thenAnswer(call -> Optional.of(storedDevice));
        when(sessions.findByDeviceIdAndStatusIn(any(), any())).thenAnswer(call -> new ArrayList<>(savedSessions));
        String second = tokenOf(service.createBootstrapToken(request("westlands-02"), COMPANY, null));

        assertTrue(service.deliverProvisioningScript(first).contains("rejected (REPLACED)"));
        assertTrue(service.deliverProvisioningScript("not-a-token").contains("rejected (UNKNOWN_COMMAND)"));

        assertTrue(service.deliverProvisioningScript(second).contains("private-key"));
        assertTrue(service.completeProvisioning(second));
        assertTrue(service.deliverProvisioningScript(second).contains("rejected (ALREADY_USED)"));

        String third = tokenOf(service.createBootstrapToken(request("westlands-02"), COMPANY, null));
        savedSessions.get(savedSessions.size() - 1).setExpiresAt(java.time.LocalDateTime.now().minusDays(1));
        assertTrue(service.deliverProvisioningScript(third).contains("rejected (EXPIRED)"));
    }

    @Test
    void aTunnelTheServerCannotPrepareIsNamedAsTheServersFault() {
        String token = tokenOf(service.createBootstrapToken(request("westlands-02"), COMPANY, null));
        org.mockito.Mockito.doThrow(new IllegalStateException("wg set wg0 failed: Operation not permitted"))
                .when(wireGuard).registerZtpPeer(anyString(), anyString());

        String script = service.deliverProvisioningScript(token);

        assertTrue(script.contains("rejected (TUNNEL_NOT_READY)"));
        assertFalse(script.contains("Operation not permitted"), "server detail stays in the server log");
        assertEquals(ProvisioningSessionStatus.PENDING, savedSessions.get(0).getStatus());
    }

    @Test
    void noCommandIsIssuedWhileTheWireGuardInterfaceIsUnusable() {
        org.mockito.Mockito.doThrow(new IllegalStateException("wg show wg0 failed: No such device"))
                .when(wireGuard).requireInterfaceReady();

        ApiException refused = assertThrows(ApiException.class,
                () -> service.createBootstrapToken(request("westlands-02"), COMPANY, null));

        assertTrue(refused.getMessage().contains("WireGuard interface"));
        verify(allocator, never()).allocate(anyString());
        verify(devices, never()).save(any());
    }

    @Test
    void theInternetPortCheckComesFromThisRegistrationOnly() {
        BootstrapTokenRequest request = request("ujamaa-2");
        request.setDownlinkInterfaces(java.util.List.of(" ether7", "ether8", "ether7"));
        BootstrapTokenResponse response = service.createBootstrapToken(request, COMPANY, null);
        ProvisioningSession first = savedSessions.get(savedSessions.size() - 1);
        assertNull(first.getExpectedUplink(), "no port given: the router detects its own");
        assertEquals("ether7,ether8", first.getDownlinkInterfaces());
        assertTrue(response.preflightCommand().contains("[:toarray \"ether7,ether8\"]"));

        String script = service.deliverProvisioningScript(tokenOf(response));
        assertTrue(script.contains(":local wanExpected \"\""));
        assertTrue(script.contains("interface=\"ether8\" comment=\"IBS downstream link\""));
        assertNull(storedRouter.getInterfaceUplink(), "no ether1 default is stored any more");

        // a router record still saying ether1 (every router linked before) never becomes the check
        storedRouter.setInterfaceUplink("ether1");
        when(devices.findByNameAndCompanyId("ujamaa-2", COMPANY)).thenAnswer(call -> Optional.of(storedDevice));
        String again = service.deliverProvisioningScript(tokenOf(service.createBootstrapToken(request("ujamaa-2"), COMPANY, null)));
        assertTrue(again.contains(":local wanExpected \"\""));
    }

    @Test
    void theInternetPortCannotAlsoFeedAnotherRouter() {
        BootstrapTokenRequest request = request("ujamaa-2");
        request.setWanInterface("sfp-sfpplus1");
        request.setDownlinkInterfaces(java.util.List.of("sfp-sfpplus1"));
        assertThrows(ApiException.class, () -> service.createBootstrapToken(request, COMPANY, null));

        request.setDownlinkInterfaces(java.util.List.of("ether7"));
        service.createBootstrapToken(request, COMPANY, null);
        assertEquals("sfp-sfpplus1", savedSessions.get(savedSessions.size() - 1).getExpectedUplink());
    }
}
