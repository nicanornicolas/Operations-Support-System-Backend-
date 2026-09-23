package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.dto.HotspotPaymentRequest;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class HotspotPaymentOrchestrator {

    private final HotspotSessionService hotspotSessionService;

    public HotspotSession initiateAndPay(HotspotPaymentRequest request) {
        HotspotSessionService.PreparedHotspotPayment prepared =
                hotspotSessionService.prepareHotspotPayment(request);
        StkPushResponseDto stkResponse = hotspotSessionService.sendHotspotStkPush(prepared);
        return hotspotSessionService.recordHotspotStkAccepted(prepared.paymentId(), stkResponse);
    }
}
