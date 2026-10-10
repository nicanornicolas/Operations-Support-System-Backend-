package com.ikonex.ibs_api.networkdevice.portal;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.platform.tenancy.TestTenantRunners;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Tier 5.1 / blueprint T-17: the hotspot portal's signed router id. */
class PortalRouterTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef-test-key";
    private static final UUID ADR = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private RouterIdSigner signer;
    private NetworkDeviceRepository devices;
    private NetworkDevice router;
    private PortalRouterFilter filter;
    private Company adrinold;

    @BeforeEach
    void setUp() {
        signer = new RouterIdSigner(KEY, "", "ACCEPT");
        devices = mock(NetworkDeviceRepository.class);
        router = new NetworkDevice();
        router.setName("adrinold-westlands");
        router.setDeviceType("MIKROTIK");
        router.setActive(true);
        router.setCompanyId("CMP-ADR-001");
        when(devices.findByPublicId(router.getPublicId())).thenReturn(Optional.of(router));
        adrinold = TestTenantRunners.company(ADR, "CMP-ADR-001");
        adrinold.setName("Adrinold");
        filter = filter(signer);
    }

    private PortalRouterFilter filter(RouterIdSigner s) {
        CompanyRepository companies = mock(CompanyRepository.class);
        when(companies.findAll()).thenReturn(List.of(adrinold));
        TenantRegistry registry = new TenantRegistry(companies);
        registry.refresh();
        return new PortalRouterFilter(s, devices, registry, new TenantRunner(companies, registry));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static MockHttpServletRequest portal(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRequestURI(path);
        return request;
    }

    @Test
    void onlyThePlatformKeyProducesAValidSignature() {
        String sig = signer.sign(router.getPublicId());
        assertEquals(Optional.of(router.getPublicId()), signer.verify(router.getPublicId().toString(), sig));
        assertTrue(signer.verify(UUID.randomUUID().toString(), sig).isEmpty());      // another router's id
        assertTrue(signer.verify(router.getPublicId().toString(), sig + "x").isEmpty());
        assertTrue(signer.verify("not-a-uuid", sig).isEmpty());
        assertTrue(signer.verify(router.getPublicId().toString(), null).isEmpty());
        assertTrue(new RouterIdSigner("another-platform-key-0123456789abcdef", "", "ACCEPT")
                .verify(router.getPublicId().toString(), sig).isEmpty());
    }

    @Test
    void pagesIssuedWithThePreviousKeyKeepWorkingAfterAKeyChange() {
        String oldSig = signer.sign(router.getPublicId());
        RouterIdSigner rotated = new RouterIdSigner("a-new-platform-key-0123456789abcdef!", KEY, "ACCEPT");
        assertTrue(rotated.verify(router.getPublicId().toString(), oldSig).isPresent());
    }

    @Test
    void misconfigurationStopsStartup() {
        assertThrows(IllegalStateException.class, () -> new RouterIdSigner(KEY, "", "strict"));
        assertThrows(IllegalStateException.class, () -> new RouterIdSigner("short", "", "ACCEPT").validate());
        assertThrows(IllegalStateException.class, () -> new RouterIdSigner("", "", "REQUIRE").validate());
        assertFalse(new RouterIdSigner("", "", "ACCEPT").canSign());
    }

    @Test
    void anonymousPortalRequestIsBoundToTheCompanyOfItsSignedRouter() throws Exception {
        MockHttpServletRequest request = portal("POST", "/api/v1/hotspot/initiate");
        request.addHeader(PortalRouterFilter.HEADER_ROUTER, router.getPublicId().toString());
        request.addHeader(PortalRouterFilter.HEADER_SIGNATURE, signer.sign(router.getPublicId()));
        AtomicReference<Binding> bound = new AtomicReference<>();
        AtomicReference<PortalRouterContext.Router> seen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            bound.set(TenantContext.current().orElse(null));
            seen.set(PortalRouterContext.current().orElse(null));
        });

        assertEquals(ADR, bound.get().tenantId());
        assertEquals(Scope.TENANT, bound.get().scope());
        assertEquals("CMP-ADR-001", seen.get().companyCode());
        assertTrue(TenantContext.current().isEmpty());          // nothing leaks to the next request
        assertTrue(PortalRouterContext.current().isEmpty());
    }

    @Test
    void forgedUnknownOrRetiredRouterIsAnswered404() throws Exception {
        String rid = router.getPublicId().toString();
        String sig = signer.sign(router.getPublicId());
        UUID unknown = UUID.randomUUID();

        assertEquals(404, status(rid, "forged"));
        assertEquals(404, status(unknown.toString(), signer.sign(unknown)));    // well signed, no such router
        router.setActive(false);
        assertEquals(404, status(rid, sig));
        router.setActive(true);
        router.setCompanyId("CMP-XXX-001");                                     // router without a known company
        assertEquals(404, status(rid, sig));
    }

    private int status(String rid, String sig) throws Exception {
        MockHttpServletRequest request = portal("GET", "/api/v1/hotspot/packages");
        request.setParameter("rid", rid);
        request.setParameter("sig", sig);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> fail("an unproven router must not reach the endpoint"));
        assertTrue(response.getContentAsString().contains(PortalRouterFilter.ERROR_ROUTER_UNKNOWN));
        return response.getStatus();
    }

    @Test
    void withoutARouterIdAcceptLetsTheOldLookupRunAndRequireRefuses() throws Exception {
        AtomicReference<Boolean> reached = new AtomicReference<>(false);
        filter.doFilter(portal("POST", "/api/v1/hotspot/initiate"), new MockHttpServletResponse(),
                (req, res) -> reached.set(TenantContext.current().isEmpty()));
        assertTrue(reached.get());                               // reached the endpoint, still unbound

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter(new RouterIdSigner(KEY, "", "REQUIRE")).doFilter(portal("POST", "/api/v1/hotspot/initiate"), response,
                (req, res) -> fail("REQUIRE must refuse a portal payment without a router id"));
        assertEquals(400, response.getStatus());
        assertTrue(response.getContentAsString().contains(PortalRouterFilter.ERROR_ROUTER_REQUIRED));
    }

    @Test
    void aSignedInCallerKeepsTheirOwnCompany() throws Exception {
        Binding staff = new Binding(UUID.randomUUID(), Scope.TENANT, "staff", null, null);
        TenantContext.bind(staff);
        MockHttpServletRequest request = portal("GET", "/api/v1/hotspot/packages");
        request.setParameter("rid", router.getPublicId().toString());
        request.setParameter("sig", signer.sign(router.getPublicId()));
        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> assertEquals(staff, TenantContext.current().orElseThrow()));
        assertEquals(staff, TenantContext.current().orElseThrow());
    }

    @Test
    void loginPageNamesTheCompanyAndCarriesOnlyThisRoutersSignedId() {
        CompanyRepository companies = mock(CompanyRepository.class);
        when(companies.findByCode("CMP-ADR-001")).thenReturn(Optional.of(adrinold));
        HotspotLoginPageService pages = new HotspotLoginPageService(signer, companies, devices,
                "https://portal.example/hotspot/", "https://api.example");

        String page = pages.render(router);

        assertTrue(page.contains("Sign in to Adrinold Wi-Fi"));
        assertTrue(page.contains("\"https://portal.example/hotspot\""));
        assertTrue(page.contains("rid=" + router.getPublicId()));
        assertTrue(page.contains("sig=" + signer.sign(router.getPublicId())));
        assertTrue(page.contains("$(mac)"));                     // RouterOS variables are left for the router
        assertFalse(page.contains("${"));
        assertEquals("https://api.example/api/v1/hotspot/branding/router/" + router.getPublicId()
                + "/login.html?sig=" + signer.sign(router.getPublicId()), pages.fetchUrl(router).orElseThrow());
        assertNull(new HotspotLoginPageService(new RouterIdSigner("", "", "ACCEPT"), companies, devices, "x", "y")
                .fetchUrl(router).orElse(null));
    }

    @Test
    void aRouterStillGetsItsPageWhenNoBrandingAddressIsConfigured() {
        HotspotLoginPageService pages = new HotspotLoginPageService(signer, mock(CompanyRepository.class), devices,
                "https://portal.example/hotspot/", "");
        String path = "/api/v1/hotspot/branding/router/" + router.getPublicId() + "/login.html?sig="
                + signer.sign(router.getPublicId());

        // nothing to fall back on: no page address, as before
        assertNull(pages.fetchUrl(router).orElse(null));
        // provisioning hands over the address the router is fetching its script from
        assertEquals("https://api.example" + path, pages.fetchUrl(router, "https://api.example/").orElseThrow());

        // a later sync has no caller address: the router's last provisioning address is used
        com.ikonex.ibs_api.networkdevice.repository.ProvisioningSessionRepository sessions =
                mock(com.ikonex.ibs_api.networkdevice.repository.ProvisioningSessionRepository.class);
        com.ikonex.ibs_api.networkdevice.entity.ProvisioningSession session =
                new com.ikonex.ibs_api.networkdevice.entity.ProvisioningSession();
        session.setBootstrapOrigin("https://api.fromsession.example");
        org.springframework.test.util.ReflectionTestUtils.setField(router, "id", 61L);
        when(sessions.findFirstByDeviceIdOrderByCreatedAtDesc(61L)).thenReturn(Optional.of(session));
        org.springframework.test.util.ReflectionTestUtils.setField(pages, "sessionRepository", sessions);
        assertEquals("https://api.fromsession.example" + path, pages.fetchUrl(router).orElseThrow());
    }
}
