package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.config.HotspotCorsCoverageValidator;
import com.ikonex.ibs_api.networkdevice.service.HotspotPackageCatalogService;
import com.ikonex.ibs_api.paymentintegration.config.PaymentAccountStartupValidator;
import com.ikonex.ibs_api.systemsetup.dto.PublicPackageResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
class HotspotPublicControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private HotspotPackageCatalogService hotspotPackageCatalogService;

    @MockBean
    private PaymentAccountStartupValidator paymentAccountStartupValidator;

    @MockBean
    private HotspotCorsCoverageValidator hotspotCorsCoverageValidator;

    @Test
    @DisplayName("GET /api/v1/hotspot/packages returns 200 with ApiResponse envelope")
    void testGetPublicHotspotPackagesReturnsEnvelope() throws Exception {
        PublicPackageResponse samplePackage = PublicPackageResponse.builder()
                .idxno(1L)
                .packageName("1 Hour 5Mbps")
                .price(BigDecimal.valueOf(20.00))
                .activeStatus(true)
                .build();

        when(hotspotPackageCatalogService.catalog(any(), any(), any(), any(), any()))
                .thenReturn(List.of(samplePackage));

        mockMvc.perform(get("/api/v1/hotspot/packages")
                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Active packages retrieved successfully"))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data[0].idxno").value(1))
                .andExpect(jsonPath("$.data[0].packageName").value("1 Hour 5Mbps"))
                .andExpect(jsonPath("$.data[0].price").value(20.00))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }
}
