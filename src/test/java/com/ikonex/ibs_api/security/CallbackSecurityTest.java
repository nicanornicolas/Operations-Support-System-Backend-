package com.ikonex.ibs_api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.customer.scheduler.CustomerDeviceSyncScheduler;
import com.ikonex.ibs_api.customer.scheduler.DisconnectScheduler;
import com.ikonex.ibs_api.customer.scheduler.ExpiryScheduler;
import com.ikonex.ibs_api.customer.scheduler.SmsScheduler;
import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.networkdevice.scheduler.DeviceHealthScheduler;
import com.ikonex.ibs_api.networkdevice.scheduler.DeviceStatusScheduler;
import com.ikonex.ibs_api.networkdevice.scheduler.SessionExpiryScheduler;
import com.ikonex.ibs_api.networkdevice.service.HotspotReconciliationService;
import com.ikonex.ibs_api.networkdiscovery.scheduler.RouterDiscoveryScheduler;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.service.TriggerPaymentService;
import com.ikonex.ibs_api.tickets.scheduler.SlaEscalationScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.profiles.active=test",
        "spring.task.scheduling.enabled=false"
})
@AutoConfigureMockMvc
public class CallbackSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean private PaymentService pppoePaymentService;
    @MockitoBean private TriggerPaymentService hotspotPaymentService;
    @MockitoBean private com.ikonex.ibs_api.customer.repository.PppoePaymentRepository pppoePaymentRepository;
    @MockitoBean private com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository hotspotPaymentRepository;

    @MockitoBean private CustomerDeviceSyncScheduler customerDeviceSyncScheduler;
    @MockitoBean private DeviceHealthScheduler deviceHealthScheduler;
    @MockitoBean private DeviceStatusScheduler deviceStatusScheduler;
    @MockitoBean private DisconnectScheduler disconnectScheduler;
    @MockitoBean private ExpiryScheduler expiryScheduler;
    @MockitoBean private HotspotReconciliationService hotspotReconciliationService;
    @MockitoBean private RouterDiscoveryScheduler routerDiscoveryScheduler;
    @MockitoBean private SessionExpiryScheduler sessionExpiryScheduler;
    @MockitoBean private SlaEscalationScheduler slaEscalationScheduler;
    @MockitoBean private SmsScheduler smsScheduler;
    @MockitoBean private com.ikonex.ibs_api.systemsetup.service.AuditLogService auditLogService;

    private MpesaCallbackDto callbackDto;

    @BeforeEach
    void setUp() {
        callbackDto = new MpesaCallbackDto();
        MpesaCallbackDto.Body body = new MpesaCallbackDto.Body();
        MpesaCallbackDto.StkCallback stk = new MpesaCallbackDto.StkCallback();
        stk.setCheckoutRequestID("ws_CO_123");
        stk.setResultCode(0);
        body.setStkCallback(stk);
        callbackDto.setBody(body);

        doNothing().when(pppoePaymentService).handleCallback(any(MpesaCallbackDto.class));
        doNothing().when(hotspotPaymentService).handleCallback(any(MpesaCallbackDto.class));
    }

    private static final List<String> CALLBACK_URLS = List.of(
            "/api/v1/pppoe/payments/callback",
            "/api/v1/hotspot/payment/callback",
            "/api/payments/mpesa/callback",
            "/api/v1/payments/mpesa/callback"
    );

    @Test
    void testCallbacks_ValidMpesaIp_Allows() throws Exception {
        for (String url : CALLBACK_URLS) {
            mockMvc.perform(post(url)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(callbackDto))
                            .with(req -> {
                                req.setRemoteAddr("196.201.212.45"); // Trusted IP
                                return req;
                            }))
                    .andDo(org.springframework.test.web.servlet.result.MockMvcResultHandlers.print())
                    .andExpect(status().isOk());
        }
    }

    @Test
    void testCallbacks_SpoofedIp_Forbidden() throws Exception {
        for (String url : CALLBACK_URLS) {
            mockMvc.perform(post(url)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(callbackDto))
                            .with(req -> {
                                req.setRemoteAddr("203.0.113.5"); // Untrusted IP
                                return req;
                            }))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void testCallbacks_ValidTokenWithBadIp_Allows() throws Exception {
        for (String url : CALLBACK_URLS) {
            mockMvc.perform(post(url)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("X-Callback-Auth-Token", "mpesa-callback-secret-token-123")
                            .content(objectMapper.writeValueAsString(callbackDto))
                            .with(req -> {
                                req.setRemoteAddr("203.0.113.5"); // Untrusted IP but valid token
                                return req;
                            }))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void testCallbacks_InvalidTokenWithBadIp_Forbidden() throws Exception {
        for (String url : CALLBACK_URLS) {
            mockMvc.perform(post(url)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("X-Callback-Auth-Token", "bad-token")
                            .content(objectMapper.writeValueAsString(callbackDto))
                            .with(req -> {
                                req.setRemoteAddr("203.0.113.5"); // Untrusted IP and invalid token
                                return req;
                            }))
                    .andExpect(status().isForbidden());
        }
    }
}
