package com.ikonex.ibs_api.bulkalerts.core.delivery;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertSetup;
import org.springframework.stereotype.Component;

/**
 * Realtime alerts need no external provider: storing the row is the delivery,
 * and the worker pushes it to live streams after marking it SENT.
 */
@Component
public class RealtimeSender implements ChannelSender {

    @Override
    public AlertChannel channel() {
        return AlertChannel.REALTIME;
    }

    @Override
    public String provider() {
        return "INAPP";
    }

    @Override
    public SendResult send(OutboundMessage message, BulkAlertSetup setup, SetupSecrets secrets) {
        return SendResult.sent(null, "Stored in inbox", null);
    }
}
