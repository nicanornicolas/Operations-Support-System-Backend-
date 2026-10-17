package com.ikonex.ibs_api.hotspotaccount;

import com.ikonex.ibs_api.paymentintegration.event.HotspotPaymentSettledEvent;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Creates or updates the device's hotspot account after a hotspot payment settles.
 * Runs after the payment is committed, on its own thread, and swallows every error: the
 * M-Pesa callback and the customer's connection never wait for it or fail because of it.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HotspotAccountPaymentListener {

    private final HotspotAccountService service;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "hotspot-account");
        thread.setDaemon(true);
        return thread;
    });

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onHotspotPaymentSettled(HotspotPaymentSettledEvent event) {
        try {
            worker.execute(() -> {
                try {
                    service.onPaymentSettled(event.paymentId());
                } catch (RuntimeException e) {
                    log.warn("[HotspotAccount] payment {}: account not updated ({}); it will be on the device's next purchase",
                            event.paymentId(), e.getMessage(), e);
                }
            });
        } catch (RuntimeException e) {
            log.warn("[HotspotAccount] payment {}: could not queue the account update: {}", event.paymentId(), e.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdown();
    }
}
