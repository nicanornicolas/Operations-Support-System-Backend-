package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.config.HotspotCorsCoverageValidator;
import com.ikonex.ibs_api.networkdevice.dto.HotspotSessionResponse;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.config.PaymentAccountStartupValidator;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
class HotspotControllerActivateVoucherTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private HotspotSessionService sessionService;

    @MockBean
    private AuditLogService auditLogService;

    @MockBean
    private PaymentAccountStartupValidator paymentAccountStartupValidator;

    @MockBean
    private HotspotCorsCoverageValidator hotspotCorsCoverageValidator;

    private static HotspotSession activeSession(String voucherCode) {
        HotspotSession session = new HotspotSession();
        session.setId(1L);
        session.setVoucherCode(voucherCode);
        session.setMacAddress("78:F2:38:8C:D1:BC");
        session.setClientPhone("MANUAL");
        session.setPayerPhone("MANUAL");
        session.setSessionStatus("ACTIVE");
        session.setExpiresAt(LocalDateTime.now().plusDays(1));
        return session;
    }

    private static HotspotSessionResponse toResponse(HotspotSession session) {
        HotspotSessionResponse response = new HotspotSessionResponse();
        response.setSessionId(session.getId());
        response.setVoucherCode(session.getVoucherCode());
        response.setMacAddress(session.getMacAddress());
        response.setSessionStatus(session.getSessionStatus());
        response.setExpiresAt(ApiTime.fromEat(session.getExpiresAt()));
        return response;
    }

    @Test
    @DisplayName("POST /api/v1/hotspot/vouchers/activate returns 200 envelope on success")
    void testActivateVoucherReturnsEnvelope() throws Exception {
        HotspotSession session = activeSession("46BFB937");
        when(sessionService.activateVoucher("46BFB937", "78:F2:38:8C:D1:BC", "10.0.0.5", null))
                .thenReturn(session);
        when(sessionService.toSessionResponse(session)).thenReturn(toResponse(session));

        mockMvc.perform(post("/api/v1/hotspot/vouchers/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "voucherCode": "46BFB937",
                                  "macAddress": "78:F2:38:8C:D1:BC",
                                  "clientIp": "10.0.0.5"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Voucher activated successfully. You are connected!"))
                .andExpect(jsonPath("$.data.sessionId").value(1))
                .andExpect(jsonPath("$.data.voucherCode").value("46BFB937"))
                .andExpect(jsonPath("$.data.macAddress").value("78:F2:38:8C:D1:BC"))
                .andExpect(jsonPath("$.data.sessionStatus").value("ACTIVE"));
    }

    @Test
    @DisplayName("Unknown voucher returns 404 with envelope status passthrough")
    void testUnknownVoucherReturnsNotFound() throws Exception {
        when(sessionService.activateVoucher(any(), any(), any(), any()))
                .thenThrow(new ApiException("Invalid or expired voucher code.", HttpStatus.NOT_FOUND));

        mockMvc.perform(post("/api/v1/hotspot/vouchers/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "voucherCode": "ZZZZZZZZ",
                                  "macAddress": "78:F2:38:8C:D1:BC"
                                }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Invalid or expired voucher code."));
    }

    @Test
    @DisplayName("Expired voucher returns 410 with envelope status passthrough")
    void testExpiredVoucherReturnsGone() throws Exception {
        when(sessionService.activateVoucher(any(), any(), any(), any()))
                .thenThrow(new ApiException("This voucher has already expired.", HttpStatus.GONE));

        mockMvc.perform(post("/api/v1/hotspot/vouchers/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "voucherCode": "46BFB937"
                                }
                                """))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("This voucher has already expired."));
    }

    @Test
    @DisplayName("Blank voucher code returns 400 with envelope status passthrough")
    void testBlankVoucherCodeReturnsBadRequest() throws Exception {
        when(sessionService.activateVoucher(any(), any(), any(), any()))
                .thenThrow(new ApiException("Voucher code is required.", HttpStatus.BAD_REQUEST));

        mockMvc.perform(post("/api/v1/hotspot/vouchers/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "voucherCode": "   "
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Voucher code is required."));
    }

    @Test
    @DisplayName("Voucher already bound to another device returns 409 with envelope status passthrough")
    void testVoucherBoundToAnotherDeviceReturnsConflict() throws Exception {
        when(sessionService.activateVoucher(any(), any(), any(), any()))
                .thenThrow(new ApiException("This voucher is already bound to another device.", HttpStatus.CONFLICT));

        mockMvc.perform(post("/api/v1/hotspot/vouchers/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "voucherCode": "46BFB937",
                                  "macAddress": "11:22:33:44:55:66"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("This voucher is already bound to another device."));
    }

    @Test
    @DisplayName("Disabled or revoked voucher returns 410 with envelope status passthrough")
    void testRevokedVoucherReturnsGone() throws Exception {
        when(sessionService.activateVoucher(any(), any(), any(), any()))
                .thenThrow(new ApiException("This voucher has been disabled or revoked.", HttpStatus.GONE));

        mockMvc.perform(post("/api/v1/hotspot/vouchers/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "voucherCode": "46BFB937"
                                }
                                """))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("This voucher has been disabled or revoked."));
    }
}