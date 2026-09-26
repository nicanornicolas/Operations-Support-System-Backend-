package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.event.HotspotPaymentSettledEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class HotspotProvisioningEventListener {

    private final HotspotSessionService hotspotSessionService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSettled(HotspotPaymentSettledEvent event) {
        provision(event.paymentId());
    }

    /**
     * Shared by the settlement event and the provisioning retry sweep. The
     * provisioning transaction rolls back as a unit on failure, so the
     * PAID_PROVISIONING_FAILED marker is written in its own transaction here.
     */
    public boolean provision(UUID paymentId) {
        try {
            hotspotSessionService.provisionSettledPayment(paymentId);
            return true;
        } catch (Exception e) {
            log.error("[Hotspot-Provisioning] Post-settlement provisioning failed for payment {}",
                    paymentId, e);
            try {
                hotspotSessionService.markHotspotPaymentProvisioningFailed(paymentId);
            } catch (Exception markEx) {
                log.error("[Hotspot-Provisioning] Could not mark payment {} PAID_PROVISIONING_FAILED",
                        paymentId, markEx);
            }
            return false;
        }
    }
}
