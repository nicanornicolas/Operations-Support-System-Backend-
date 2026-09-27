package com.ikonex.ibs_api.tv.service;

import com.ikonex.ibs_api.paymentintegration.event.TvPaymentSettledEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Provisions a TV payment only after its settlement committed: the money record
 * can never be rolled back by a provisioning failure, and provisioning never runs
 * for a settlement that did not commit. Failures park the payment for the sweep.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TvPaymentSettledListener {

    private final TvPaymentProvisioningService provisioningService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSettled(TvPaymentSettledEvent event) {
        TvPaymentProvisioningService.Outcome outcome = provisioningService.provision(event.paymentId());
        log.info("[TV-PROVISION] Settlement listener outcome for payment {}: {}", event.paymentId(), outcome);
    }
}
