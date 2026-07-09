package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageRequest;
import com.ikonex.ibs_api.systemsetup.dto.NetPackagePatchRequest;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class NetPackageServiceTest {

    @Mock
    private NetPackageRepository netPackageRepository;

    @InjectMocks
    private NetPackageService netPackageService;

    private NetPackageRequest validRequest;
    private NetPackage pkgEntity;

    @BeforeEach
    void setUp() {
        validRequest = new NetPackageRequest();
        validRequest.setPackageName("Premium 10Mbps");
        validRequest.setPrice(BigDecimal.valueOf(1500.0));
        validRequest.setPackageCategory("Hotspot");
        validRequest.setValidityType("Days");
        validRequest.setValidityValue(30);
        validRequest.setBandwidthType("Unlimited");
        validRequest.setSpeedDownload(10);
        validRequest.setSpeedUpload(10);
        validRequest.setMaxDevices(3);

        pkgEntity = NetPackage.builder()
                .idxno(1L)
                .packageName("Premium 10Mbps")
                .price(BigDecimal.valueOf(1500.0))
                .packageCategory("Hotspot")
                .validityType("Days")
                .validityValue(30)
                .bandwidthType("Unlimited")
                .speedDownload(10)
                .speedUpload(10)
                .maxDevices(3)
                .build();
    }

    @Test
    void testCreatePackage_Valid() {
        when(netPackageRepository.existsByPackageNameIgnoreCase(anyString())).thenReturn(false);
        when(netPackageRepository.save(any(NetPackage.class))).thenReturn(pkgEntity);

        NetPackageResponse response = netPackageService.create(validRequest);

        assertNotNull(response);
        assertEquals("Premium 10Mbps", response.getPackageName());
        assertEquals(3, response.getMaxDevices());
        verify(netPackageRepository, times(1)).save(any(NetPackage.class));
    }

    @Test
    void testCreatePackage_InvalidMaxDevices() {
        validRequest.setMaxDevices(0);

        ApiException exception = assertThrows(ApiException.class, () -> {
            netPackageService.create(validRequest);
        });

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("maxDevices must be at least 1", exception.getMessage());
        verify(netPackageRepository, never()).save(any(NetPackage.class));
    }

    @Test
    void testPatchPackage_Valid() {
        NetPackagePatchRequest patchRequest = new NetPackagePatchRequest();
        patchRequest.setMaxDevices(5);

        when(netPackageRepository.findById(1L)).thenReturn(Optional.of(pkgEntity));
        when(netPackageRepository.save(any(NetPackage.class))).thenAnswer(invocation -> invocation.getArgument(0));

        NetPackageResponse response = netPackageService.patch(1L, patchRequest);

        assertNotNull(response);
        assertEquals(5, response.getMaxDevices());
    }

    @Test
    void testPatchPackage_InvalidMaxDevices() {
        NetPackagePatchRequest patchRequest = new NetPackagePatchRequest();
        patchRequest.setMaxDevices(-1);

        when(netPackageRepository.findById(1L)).thenReturn(Optional.of(pkgEntity));

        ApiException exception = assertThrows(ApiException.class, () -> {
            netPackageService.patch(1L, patchRequest);
        });

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("maxDevices must be at least 1", exception.getMessage());
        verify(netPackageRepository, never()).save(any(NetPackage.class));
    }
}
