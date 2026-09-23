package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.event.HotspotPaymentSettledEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class HotspotProvisioningEventListener {

    private final HotspotSessionService hotspotSessionService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSettled(HotspotPaymentSettledEvent event) {
        try {
            hotspotSessionService.provisionSettledPayment(event.paymentId());
        } catch (Exception e) {
            log.error("[Hotspot-Provisioning] Post-settlement provisioning failed for payment {}",
                    event.paymentId(), e);
        }
    }
}
