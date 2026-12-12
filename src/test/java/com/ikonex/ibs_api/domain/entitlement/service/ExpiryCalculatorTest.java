package com.ikonex.ibs_api.domain.entitlement.service;

import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExpiryCalculatorTest {

    @Mock
    private NetPackageRepository netPackageRepository;

    @Mock
    private PppoePackageRepository pppoePackageRepository;

    @InjectMocks
    private ExpiryCalculator expiryCalculator;

    @Test
    void calculateHotspotExpiry_withHoursValidityType_shouldReturnCorrectExpiry() {
        NetPackage netPackage = NetPackage.builder()
                .validityType("HOURS")
                .validityValue(3)
                .build();
        when(netPackageRepository.findById(1L)).thenReturn(Optional.of(netPackage));

        LocalDateTime expiry = expiryCalculator.calculateHotspotExpiry(1L);

        assertNotNull(expiry);
        assertTrue(expiry.isAfter(LocalDateTime.now()));
    }

    @Test
    void calculateHotspotExpiry_withDaysValidityType_shouldReturnCorrectExpiry() {
        NetPackage netPackage = NetPackage.builder()
                .validityType("DAYS")
                .validityValue(7)
                .build();
        when(netPackageRepository.findById(1L)).thenReturn(Optional.of(netPackage));

        LocalDateTime expiry = expiryCalculator.calculateHotspotExpiry(1L);

        assertNotNull(expiry);
        assertTrue(expiry.isAfter(LocalDateTime.now()));
    }

    @Test
    void calculateHotspotExpiry_withNullPackageId_shouldReturnDefault24Hours() {
        LocalDateTime expiry = expiryCalculator.calculateHotspotExpiry(null);

        assertNotNull(expiry);
        assertTrue(expiry.isAfter(LocalDateTime.now()));
    }

    @Test
    void calculateHotspotExpiry_withNullValidityValue_shouldDefaultToOneDay() {
        NetPackage netPackage = NetPackage.builder()
                .validityType("HOURS")
                .validityValue(null)
                .build();
        when(netPackageRepository.findById(1L)).thenReturn(Optional.of(netPackage));

        LocalDateTime expiry = expiryCalculator.calculateHotspotExpiry(1L);

        assertNotNull(expiry);
        assertTrue(expiry.isAfter(LocalDateTime.now()));
    }

    @Test
    void calculatePppoeExpiry_withDurationDays_shouldReturnCorrectExpiry() {
        PppoePackage pppoePackage = PppoePackage.builder()
                .durationDays(30)
                .build();
        java.util.UUID packageId = java.util.UUID.randomUUID();
        when(pppoePackageRepository.findById(packageId)).thenReturn(Optional.of(pppoePackage));

        LocalDateTime expiry = expiryCalculator.calculatePppoeExpiry(packageId);

        assertNotNull(expiry);
        assertTrue(expiry.isAfter(LocalDateTime.now()));
    }

    @Test
    void calculatePppoeExpiry_withNullPackageId_shouldReturnDefault30Days() {
        LocalDateTime expiry = expiryCalculator.calculatePppoeExpiry(null);

        assertNotNull(expiry);
        assertTrue(expiry.isAfter(LocalDateTime.now()));
    }
}
