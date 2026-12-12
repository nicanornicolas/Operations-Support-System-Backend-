package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.network.infrastructure.entity.Location;
import com.ikonex.ibs_api.network.infrastructure.entity.Station;
import com.ikonex.ibs_api.network.infrastructure.repository.StationRepository;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CompanyAssignmentCascadeTest {

    private StationRepository stationRepository;
    private CompanyAssignmentCascade cascade;

    @BeforeEach
    void setUp() {
        stationRepository = mock(StationRepository.class);
        cascade = new CompanyAssignmentCascade(stationRepository);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void login(String role, String companyScope) {
        UserPrincipal principal = UserPrincipal.builder()
                .username("tester")
                .role(role)
                .companyScope(companyScope)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, java.util.List.of()));
    }

    @Test
    void locksStaffToAuthenticatedCompanyScope() {
        login("02", "CMP-BSM-001");
        assertEquals("CMP-BSM-001", cascade.resolve(null, null));
        assertEquals("CMP-BSM-001", cascade.resolve("CMP-BSM-001", null));
    }

    @Test
    void rejectsStaffRequestingAnotherCompany() {
        login("02", "CMP-BSM-001");
        ApiException ex = assertThrows(ApiException.class,
                () -> cascade.resolve("CMP-BDK-001", null));
        assertTrue(ex.getMessage().contains("scope mismatch"));
    }

    @Test
    void rejectsStaffWithoutCompanyScope() {
        login("02", null);
        ApiException ex = assertThrows(ApiException.class, () -> cascade.resolve(null, null));
        assertTrue(ex.getMessage().contains("Company scope missing"));
    }

    @Test
    void superAdminUsesExplicitOverride() {
        login("SYSADMIN", null);
        assertEquals("CMP-ADR-001", cascade.resolve("CMP-ADR-001", null));
    }

    @Test
    void superAdminInheritsCompanyFromStationLocation() {
        login("SYSADMIN", null);
        Location location = new Location();
        location.setCompanyId("CMP-ADR-001");
        Station station = new Station();
        station.setLocation(location);
        when(stationRepository.findById(99L)).thenReturn(Optional.of(station));

        assertEquals("CMP-ADR-001", cascade.resolve(null, 99L));
    }

    @Test
    void superAdminWithoutCompanyOrStationFailsClosed() {
        login("SYSADMIN", null);
        ApiException ex = assertThrows(ApiException.class, () -> cascade.resolve(null, null));
        assertTrue(ex.getMessage().contains("Unable to resolve company"));
    }

    @Test
    void superAdminWithUnknownStationThrowsNotFound() {
        login("SYSADMIN", null);
        when(stationRepository.findById(99L)).thenReturn(Optional.empty());
        assertThrows(ApiException.class, () -> cascade.resolve(null, 99L));
    }
}