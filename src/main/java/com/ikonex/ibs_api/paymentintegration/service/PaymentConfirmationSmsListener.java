package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.paymentintegration.event.PaymentConfirmedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.math.RoundingMode;

/**
 * Texts the payer once per receipt after a payment is recorded (hotspot, TV, PPPoE, cash or bank).
 * Runs after the settlement committed and never throws: a message that cannot be queued is
 * logged and the payment stands. Switched off with {@code payments.confirmation-sms.enabled=false}.
 */
@Slf4j
@Component
public class PaymentConfirmationSmsListener {

    static final String TEMPLATE = "PAYMENT_CONFIRMED";

    private final SmsService smsService;
    private final boolean enabled;

    public PaymentConfirmationSmsListener(SmsService smsService,
                                          @Value("${payments.confirmation-sms.enabled:true}") boolean enabled) {
        this.smsService = smsService;
        this.enabled = enabled;
        log.info("[SMS] payments.confirmation-sms.enabled={}", enabled);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onConfirmed(PaymentConfirmedEvent event) {
        if (!enabled || event.reference() == null || event.reference().isBlank()) {
            return;
        }
        try {
            smsService.enqueue(new SmsService.SmsRequest(event.phone(), message(event), TEMPLATE,
                    event.companyCode(), event.customerIdxno(), TEMPLATE + ":" + event.reference()));
        } catch (RuntimeException e) {
            log.warn("[SMS] payment confirmation not queued for {}: {}", event.reference(), e.getMessage());
        }
    }

    static String message(PaymentConfirmedEvent event) {
        String amount = event.amount() == null ? "" : " of KES " + event.amount().setScale(0, RoundingMode.HALF_UP).toPlainString();
        String what = switch (event.service() == null ? "" : event.service()) {
            case "HOTSPOT" -> " Your device is being connected.";
            case "TV" -> " Your TV is being connected.";
            case "PPPOE", "MANUAL" -> " Your internet subscription is renewed.";
            default -> "";
        };
        return "Payment" + amount + " received, ref " + event.reference().trim() + "." + what + " Thank you.";
    }
}
