package com.ikonex.ibs_api.bulkalerts.core.delivery;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertSetup;

/**
 * Sends one message through one provider. Implementations must not throw for
 * provider errors: they return a SendResult saying whether a retry makes sense.
 * Add a provider (e.g. Twilio) by adding a bean that implements this.
 */
public interface ChannelSender {

    AlertChannel channel();

    /** Provider code from bulk_alert_setup.provider, e.g. AFRICASTALKING, SMTP. Ignored for REALTIME. */
    String provider();

    /**
     * @param setup decrypted credentials; null for REALTIME
     */
    SendResult send(OutboundMessage message, BulkAlertSetup setup, SetupSecrets secrets);

    /** The one message to deliver. */
    record OutboundMessage(Long logId, String recipient, String recipientName, String subject, String body) {
    }

    /** Decrypted secrets of the setup, kept out of the entity so they are never persisted in clear. */
    record SetupSecrets(String smsApiKey, String mailPassword) {
        public static final SetupSecrets NONE = new SetupSecrets(null, null);
    }
}
