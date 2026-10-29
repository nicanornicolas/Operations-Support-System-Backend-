package com.ikonex.ibs_api.notification.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** SMS for the IBS queue (SmsDispatcher), sent through NotifyHub. */
@Service
@RequiredArgsConstructor
public class NotifyHubSmsSenderService implements SmsSenderService {

    private final NotifyHubClient notifyHub;
    private final SenderIdentityService senderIdentity;

    @Override
    public SmsSendResult sendSms(String phoneNumber, String message) {
        // the company's own sender ID when one is set; otherwise NotifyHub's default for the business
        NotifyHubClient.Result r = notifyHub.send(NotifyHubClient.Message.sms(phoneNumber, message)
                .withFrom(senderIdentity.current().smsSenderId()));
        if (r.accepted()) {
            return SmsSendResult.accepted(r.status(), r.id(), null);
        }
        return r.retryable() ? SmsSendResult.retryable(r.status(), r.error())
                             : SmsSendResult.rejected(r.status(), r.error());
    }
}