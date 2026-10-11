package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.systemsetup.dto.PublicPackageResponse;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.sql.ResultSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Where a package is offered: every router of its company, or only the ones switched on. */
class PackageRouterServiceTest {

    private static final String ADR = "CMP-ADR-001";
    private static final long WESTLANDS = 54L;
    private static final long BRAZIL = 61L;

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final NetPackageRepository packages = mock(NetPackageRepository.class);
    private final NetworkDeviceRepository devices = mock(NetworkDeviceRepository.class);
    private final CompanyAccess companyAccess = mock(CompanyAccess.class);
    private final PackageRouterService service = new PackageRouterService(jdbc, packages, devices,
            mock(CompanyAssignment.class), companyAccess);

    private NetPackage pkg;

    private static NetworkDevice router(long id, String name) {
        NetworkDevice d = new NetworkDevice();
        d.setId(id);
        d.setName(name);
        d.setDeviceType("MIKROTIK");
        d.setCompanyId(ADR);
        d.setActive(true);
        return d;
    }

    /** The rows of net_package_routers the service will read for package 7. */
    private void linked(Long... routerIds) {
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(1);
            for (Long routerId : routerIds) {
                ResultSet rs = mock(ResultSet.class);
                when(rs.getLong(1)).thenReturn(7L);
                when(rs.getLong(2)).thenReturn(routerId);
                handler.processRow(rs);
            }
            return null;
        }).when(jdbc).query(contains("FROM net_package_routers WHERE package_id IN"), any(RowCallbackHandler.class),
                any(Object[].class));
    }

    @BeforeEach
    void setUp() {
        pkg = NetPackage.builder().idxno(7L).packageName("Daily 20").companyId(ADR).build();
        when(packages.findById(7L)).thenReturn(Optional.of(pkg));
        when(devices.findByActiveTrueAndCompanyIdIgnoreCase(ADR))
                .thenReturn(List.of(router(WESTLANDS, "ADRINOLD-WESTLANDS"), router(BRAZIL, "ADRINOLD-BRAZIL")));
    }

    @Test
    void aPackageIsOfferedEverywhereUntilARouterIsSwitchedOff() {
        assertEquals("ALL", pkg.getRouterScope());
        assertTrue(service.offeredOn(pkg, WESTLANDS));
        assertTrue(service.offeredOn(pkg, null));           // an unidentified router still gets ALL packages
        assertDoesNotThrow(() -> service.requireOfferedOn(pkg, BRAZIL));
    }

    @Test
    void switchingOneRouterOffKeepsTheOtherRoutersOn() {
        service.toggle(7L, BRAZIL, false);

        assertEquals("SELECTED", pkg.getRouterScope());
        ArgumentCaptor<Object> routerId = ArgumentCaptor.forClass(Object.class);
        verify(jdbc, atLeastOnce()).update(contains("INSERT INTO net_package_routers"), routerId.capture(), any(), eq(7L));
        assertEquals(List.of(WESTLANDS), routerId.getAllValues());
    }

    @Test
    void switchingTheLastRouterBackOnReturnsThePackageToAllRouters() {
        pkg.setRouterScope("SELECTED");
        linked(WESTLANDS);

        service.toggle(7L, BRAZIL, true);

        assertEquals("ALL", pkg.getRouterScope());
        verify(jdbc, never()).update(contains("INSERT INTO net_package_routers"), any(), any(), any());
    }

    @Test
    void aSelectedPackageIsRefusedOnARouterItIsNotSwitchedOnForAndOnAnUnknownRouter() {
        pkg.setRouterScope("SELECTED");
        when(jdbc.queryForObject(contains("FROM net_package_routers WHERE package_id = ? AND router_id = ?"),
                eq(Integer.class), eq(7L), eq(WESTLANDS))).thenReturn(1);
        when(jdbc.queryForObject(contains("FROM net_package_routers WHERE package_id = ? AND router_id = ?"),
                eq(Integer.class), eq(7L), eq(BRAZIL))).thenReturn(0);

        assertTrue(service.offeredOn(pkg, WESTLANDS));
        assertFalse(service.offeredOn(pkg, BRAZIL));
        assertFalse(service.offeredOn(pkg, null));
        CodedApiException ex = assertThrows(CodedApiException.class, () -> service.requireOfferedOn(pkg, BRAZIL));
        assertEquals(PackageRouterService.PACKAGE_NOT_OFFERED_HERE, ex.getCode());
    }

    @Test
    void thePortalListLeavesOutPackagesSwitchedOffForItsRouter() {
        PublicPackageResponse everywhere = mock(PublicPackageResponse.class);
        PublicPackageResponse westlandsOnly = mock(PublicPackageResponse.class);
        when(everywhere.getIdxno()).thenReturn(1L);
        when(westlandsOnly.getIdxno()).thenReturn(7L);
        when(jdbc.queryForList(contains("router_scope = 'SELECTED'"), eq(Long.class), any(Object[].class)))
                .thenReturn(List.of(7L));
        when(jdbc.queryForList(contains("WHERE router_id = ?"), eq(Long.class), eq(WESTLANDS))).thenReturn(List.of(7L));
        when(jdbc.queryForList(contains("WHERE router_id = ?"), eq(Long.class), eq(BRAZIL))).thenReturn(List.of());

        List<PublicPackageResponse> catalog = List.of(everywhere, westlandsOnly);
        assertEquals(2, service.filterOfferedOn(catalog, WESTLANDS).size());
        assertEquals(List.of(everywhere), service.filterOfferedOn(catalog, BRAZIL));
        assertEquals(List.of(everywhere), service.filterOfferedOn(catalog, null));
    }

    @Test
    void aRouterOfAnotherCompanyCannotBeSwitchedOn() {
        assertThrows(ApiException.class, () -> service.toggle(7L, 999L, true));
        assertThrows(ApiException.class, () -> service.setRouters(7L,
                new PackageRouterService.RoutersRequest("SELECTED", List.of(WESTLANDS, 999L))));
        assertEquals("ALL", pkg.getRouterScope());
    }

    @Test
    void voucherStockIsOnlyMadeForARouterThePackageIsSoldOn() {
        NetworkDevice westlands = router(WESTLANDS, "ADRINOLD-WESTLANDS");
        NetworkDevice brazil = router(BRAZIL, "ADRINOLD-BRAZIL");

        // sold everywhere: any router, or none named
        assertDoesNotThrow(() -> service.requireMintableOn(pkg, brazil, true));
        assertDoesNotThrow(() -> service.requireMintableOn(pkg, westlands, false));

        pkg.setRouterScope("SELECTED");
        when(jdbc.queryForObject(contains("FROM net_package_routers WHERE package_id = ? AND router_id = ?"),
                eq(Integer.class), eq(7L), eq(WESTLANDS))).thenReturn(1);
        when(jdbc.queryForObject(contains("FROM net_package_routers WHERE package_id = ? AND router_id = ?"),
                eq(Integer.class), eq(7L), eq(BRAZIL))).thenReturn(0);

        assertDoesNotThrow(() -> service.requireMintableOn(pkg, westlands, true));
        CodedApiException elsewhere = assertThrows(CodedApiException.class,
                () -> service.requireMintableOn(pkg, brazil, true));
        assertEquals(PackageRouterService.PACKAGE_NOT_OFFERED_HERE, elsewhere.getCode());
        assertTrue(elsewhere.getMessage().contains("ADRINOLD-BRAZIL"));
        // not tied to a router: such a voucher could be redeemed at any site
        CodedApiException unnamed = assertThrows(CodedApiException.class,
                () -> service.requireMintableOn(pkg, westlands, false));
        assertEquals(PackageRouterService.PACKAGE_NEEDS_ROUTER, unnamed.getCode());
    }
}
