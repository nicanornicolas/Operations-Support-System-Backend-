package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.network.infrastructure.dto.LocationUpdateRequest;
import com.ikonex.ibs_api.network.infrastructure.dto.StationResponse;
import com.ikonex.ibs_api.network.infrastructure.dto.StationUpdateRequest;
import com.ikonex.ibs_api.network.infrastructure.entity.Location;
import com.ikonex.ibs_api.network.infrastructure.entity.Station;
import com.ikonex.ibs_api.network.infrastructure.repository.LocationRepository;
import com.ikonex.ibs_api.network.infrastructure.repository.RegionRepository;
import com.ikonex.ibs_api.network.infrastructure.repository.StationRepository;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Renaming a location or station stays inside the caller's company; lists are per company. */
class SiteRenameAndListTest {

    private LocationRepository locations;
    private StationRepository stations;
    private StationScopeGuard guard;
    private InfrastructureServiceImpl service;

    @BeforeEach
    void setUp() {
        locations = mock(LocationRepository.class);
        stations = mock(StationRepository.class);
        guard = mock(StationScopeGuard.class);
        when(stations.save(any())).thenAnswer(i -> i.getArgument(0));
        when(locations.save(any())).thenAnswer(i -> i.getArgument(0));
        service = new InfrastructureServiceImpl(mock(RegionRepository.class), locations, stations,
                mock(MikrotikClientManager.class), mock(AesEncryptionUtil.class), mock(NetworkRouterRepository.class),
                mock(NetworkDeviceRepository.class), mock(RouterNamingService.class), mock(CompanyAssignmentCascade.class),
                guard, mock(CompanyAssignment.class));
        var principal = UserPrincipal.builder().username("admin").role("01").companyId("CMP-BEDAK").companyScope("CMP-BEDAK").build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, "", List.of(new SimpleGrantedAuthority("ROLE_01"))));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aStationIsRenamedAndItsKindsCorrected() {
        Station station = station("Old name");
        when(guard.requireStation(5L)).thenReturn(station);
        StationUpdateRequest request = new StationUpdateRequest();
        request.setName("  Westlands Mall roof ");
        request.setPowerType("solar");

        StationResponse response = service.updateStation(5L, request);

        assertEquals("Westlands Mall roof", response.getName());
        assertEquals("SOLAR", station.getPowerType());
        assertEquals("FIBER", station.getBackhaulType());
    }

    @Test
    void anotherCompanysStationIsNotFound() {
        when(guard.requireStation(9L)).thenThrow(new ApiException("Station not found", HttpStatus.NOT_FOUND));
        StationUpdateRequest request = new StationUpdateRequest();
        request.setName("x");
        assertThrows(ApiException.class, () -> service.updateStation(9L, request));
        verify(stations, never()).save(any());
    }

    @Test
    void aLocationIsRenamedThroughTheCompanyCheck() {
        Location location = Location.builder().idxno(3L).name("Old").companyId("CMP-BEDAK")
                .region(com.ikonex.ibs_api.network.infrastructure.entity.Region.builder().idxno(1L).name("Nairobi").build()).build();
        when(guard.requireLocation(eq(3L), any())).thenReturn(location);
        LocationUpdateRequest request = new LocationUpdateRequest();
        request.setName("Westlands");

        assertEquals("Westlands", service.updateLocation(3L, request).getName());
    }

    @Test
    void theStationListIsTheCallersCompany() {
        when(stations.findByLocation_CompanyId("CMP-BEDAK")).thenReturn(List.of(station("b"), station("A")));

        List<StationResponse> list = service.getCompanyStations();

        assertEquals(List.of("A", "b"), list.stream().map(StationResponse::getName).toList());
        verify(stations, never()).findAll();
    }

    @Test
    void theLocationListIsTheCallersCompany() {
        service.getCompanyLocations();
        verify(locations).findByCompanyId("CMP-BEDAK");
        verify(locations, never()).findAll();
    }

    private static Station station(String name) {
        Location location = Location.builder().idxno(3L).name("Westlands").companyId("CMP-BEDAK").build();
        return Station.builder().idxno(5L).name(name).location(location).powerType("GRID").backhaulType("FIBER").build();
    }
}
